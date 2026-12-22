package compote.inject;

import compote.inject.ContainerWriter.Argument;
import compote.inject.ContainerWriter.BeanCode;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.classfile.ClassFile;
import java.lang.constant.ClassDesc;
import java.lang.constant.DirectMethodHandleDesc;
import java.lang.constant.MethodHandleDesc;
import java.lang.constant.MethodTypeDesc;
import java.lang.reflect.ClassFileFormatVersion;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.SortedMap;
import java.util.SortedSet;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Collectors;
import javax.annotation.processing.AbstractProcessor;
import javax.annotation.processing.RoundEnvironment;
import javax.lang.model.SourceVersion;
import javax.lang.model.element.AnnotationMirror;
import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.ModuleElement;
import javax.lang.model.element.NestingKind;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.VariableElement;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.util.ElementFilter;
import javax.tools.Diagnostic;

/**
 * Resolves the beans of a module in the first round and writes {@code <module name>.Beans}, the
 * container, as bytecode, so that the module's own sources can use it. Every injection point is
 * resolved here: a missing or ambiguous bean, or a cycle of constructors, is a compilation error
 * at the element concerned.
 *
 * <p>A bean is a concrete class annotated {@code @Singleton}, or with a constructor annotated
 * {@code @Inject}: injection goes through that constructor (or the one without parameters of a
 * {@code @Singleton}). A public static method annotated {@code @Singleton} is a factory: its
 * result is a singleton bean of its return type, for types the module does not write, or values
 * computed at build time with {@code @Comptime}. Each parameter of a constructor or factory is a
 * bean type, or {@code Provider<T>} for a lazy one, possibly with qualifiers ({@code @Named} or
 * annotations annotated {@code @Qualifier}). A bean matches a parameter when it is assignable to
 * its type and carries exactly its qualifiers.
 */
final class InjectProcessor extends AbstractProcessor {

    private static final String INJECT = "jakarta.inject.Inject";
    private static final String SINGLETON = "jakarta.inject.Singleton";
    private static final String QUALIFIER = "jakarta.inject.Qualifier";
    private static final String SCOPE = "jakarta.inject.Scope";
    private static final String PROVIDER = "jakarta.inject.Provider";

    private static final String CONTAINER_CLASS = "Beans";

    private final String moduleName;
    private boolean generated;
    private Container container;

    /** @param moduleName the module compiled, which names the container's package */
    InjectProcessor(String moduleName) {
        this.moduleName = moduleName;
    }

    /**
     * A bean: the constructor or factory method creating it, and what each of its parameters needs.
     *
     * @param name       the class's binary name, or {@code Owner.method(parameter types)} for a factory
     * @param qualifiers the qualifiers on its class or factory method
     */
    private record Bean(ExecutableElement creator, String name, boolean singleton, SortedSet<String> qualifiers,
                        List<Point> points) {

        /** Where the bean is declared: the class of its constructor, or its factory method. */
        Element origin() {
            return originOf(creator);
        }

        /** The type the bean is: the class of its constructor, or the return type of its factory. */
        TypeMirror type() {
            if (creator.getKind() == ElementKind.CONSTRUCTOR) {
                return creator.getEnclosingElement().asType();
            }
            return creator.getReturnType();
        }
    }

    /** A parameter of a constructor or factory: the bean type it needs, its qualifiers, and whether it takes a Provider. */
    private record Point(VariableElement parameter, TypeMirror target, SortedSet<String> qualifiers, boolean provider) {
    }

    /** The container written, once the first round is over; null before, or if the beans have errors. */
    Container container() {
        return container;
    }

    @Override
    public Set<String> getSupportedAnnotationTypes() {
        return Set.of("*");
    }

    @Override
    public SourceVersion getSupportedSourceVersion() {
        return SourceVersion.latestSupported();
    }

    @Override
    public boolean process(Set<? extends TypeElement> annotations, RoundEnvironment round) {
        var elements = processingEnv.getElementUtils();
        var inject = elements.getTypeElement(INJECT);
        var singleton = elements.getTypeElement(SINGLETON);
        if (round.processingOver() || inject == null || singleton == null) {
            return false;
        }
        var candidates = candidates(round, inject, singleton);
        if (generated) {
            candidates.forEach(type -> error(type, "bean generated after the container was written is not injected"));
            return false;
        }
        generated = true;
        var beans = candidates.stream().map(this::bean).flatMap(Optional::stream).toList();
        if (beans.size() != candidates.size()) {
            return false;
        }
        var code = resolve(beans);
        if (code.isEmpty() || hasCycle(beans, code.get())) {
            return false;
        }
        write(beans, code.get());
        return false;
    }

    /**
     * Classes annotated {@code @Singleton} or with an {@code @Inject} constructor, and methods
     * annotated {@code @Singleton}, by name.
     */
    private List<Element> candidates(RoundEnvironment round, TypeElement inject, TypeElement singleton) {
        var candidates = new TreeMap<String, Element>();
        for (var element : round.getElementsAnnotatedWith(singleton)) {
            if (element instanceof TypeElement type) {
                candidates.put(binaryName(type), type);
            } else if (element instanceof ExecutableElement method && method.getKind() == ElementKind.METHOD) {
                candidates.put(factoryName(method), method);
            } else {
                error(element, "@Singleton marks a bean class or a static factory method");
            }
        }
        for (var element : round.getElementsAnnotatedWith(inject)) {
            if (element.getKind() == ElementKind.CONSTRUCTOR) {
                var type = (TypeElement) element.getEnclosingElement();
                candidates.put(binaryName(type), type);
            } else {
                error(element, "only constructors are injected: take this value as a constructor parameter");
            }
        }
        return List.copyOf(candidates.values());
    }

    private Optional<Bean> bean(Element candidate) {
        if (candidate instanceof TypeElement type) {
            return classBean(type);
        }
        return factoryBean((ExecutableElement) candidate);
    }

    private Optional<Bean> classBean(TypeElement type) {
        var valid = checkScopes(type, "a bean is @Singleton, or a new instance for each injection");
        if (type.getKind() != ElementKind.CLASS && type.getKind() != ElementKind.RECORD
                || type.getModifiers().contains(Modifier.ABSTRACT)) {
            valid = error(type, "a bean must be a concrete class");
        }
        if (!type.getTypeParameters().isEmpty()) {
            valid = error(type, "a bean class cannot have type parameters");
        }
        if (!isAccessible(type)) {
            valid = error(type, "a bean class must be public, and a nested one a static member of a public class");
        }
        var constructor = constructor(type);
        if (constructor.isEmpty()) {
            return Optional.empty();
        }
        return bean(constructor.get(), binaryName(type), hasAnnotation(type, SINGLETON), valid);
    }

    /** A public static method annotated {@code @Singleton}, in a public class. */
    private Optional<Bean> factoryBean(ExecutableElement method) {
        var valid = checkScopes(method, "a factory method makes a @Singleton");
        if (!method.getModifiers().contains(Modifier.STATIC)) {
            valid = error(method, "a factory method must be static");
        }
        if (!method.getModifiers().contains(Modifier.PUBLIC) || !isAccessible((TypeElement) method.getEnclosingElement())) {
            valid = error(method, "a factory method must be public, in a public class (a nested one static)");
        }
        if (!method.getTypeParameters().isEmpty()) {
            valid = error(method, "a factory method cannot have type parameters");
        }
        if (method.getReturnType().getKind() != TypeKind.DECLARED) {
            valid = error(method, "a factory method returns a class or interface type, not " + method.getReturnType());
        }
        return bean(method, factoryName(method), true, valid);
    }

    /** The bean {@code creator} makes, once its parameters are checked; empty if anything was reported. */
    private Optional<Bean> bean(ExecutableElement creator, String name, boolean singleton, boolean valid) {
        var points = new ArrayList<Point>();
        for (var parameter : creator.getParameters()) {
            var point = point(parameter);
            point.ifPresent(points::add);
            valid &= point.isPresent();
        }
        if (!valid) {
            return Optional.empty();
        }
        return Optional.of(new Bean(creator, name, singleton, qualifiers(originOf(creator)), List.copyOf(points)));
    }

    /** Reports every scope on {@code element} other than {@code @Singleton}; returns whether there was none. */
    private boolean checkScopes(Element element, String rule) {
        var valid = true;
        for (var scope : annotationsAnnotatedWith(element, SCOPE)) {
            if (!isNamed(scope.getAnnotationType(), SINGLETON)) {
                valid = error(element, "unsupported scope " + scope + ": " + rule);
            }
        }
        return valid;
    }

    private static Element originOf(ExecutableElement creator) {
        if (creator.getKind() == ElementKind.CONSTRUCTOR) {
            return creator.getEnclosingElement();
        }
        return creator;
    }

    /** {@code Owner.method(parameter types)}: overloads are distinct factories. */
    private String factoryName(ExecutableElement method) {
        var parameters = method.getParameters().stream()
                .map(parameter -> processingEnv.getTypeUtils().erasure(parameter.asType()).toString())
                .collect(Collectors.joining(", "));
        return binaryName((TypeElement) method.getEnclosingElement()) + "." + method.getSimpleName() + "(" + parameters + ")";
    }

    /** The {@code @Inject} constructor, otherwise the one without parameters. */
    private Optional<ExecutableElement> constructor(TypeElement type) {
        var constructors = ElementFilter.constructorsIn(type.getEnclosedElements());
        var injected = constructors.stream()
                .filter(constructor -> hasAnnotation(constructor, INJECT))
                .toList();
        if (injected.size() > 1) {
            injected.forEach(constructor -> error(constructor, "a bean has a single @Inject constructor"));
            return Optional.empty();
        }
        var chosen = injected.stream().findFirst()
                .or(() -> constructors.stream().filter(constructor -> constructor.getParameters().isEmpty()).findFirst());
        if (chosen.isEmpty()) {
            error(type, "a bean needs a constructor annotated @Inject, or one without parameters");
            return Optional.empty();
        }
        if (!chosen.get().getModifiers().contains(Modifier.PUBLIC)) {
            error(chosen.get(), "the constructor injecting a bean must be public");
            return Optional.empty();
        }
        return chosen;
    }

    private Optional<Point> point(VariableElement parameter) {
        var type = parameter.asType();
        if (type.getKind() != TypeKind.DECLARED) {
            error(parameter, "an injected parameter has a class or interface type, not " + type);
            return Optional.empty();
        }
        var declared = (DeclaredType) type;
        var provider = isNamed(declared, PROVIDER);
        var target = type;
        if (provider) {
            if (declared.getTypeArguments().size() != 1
                    || declared.getTypeArguments().getFirst().getKind() != TypeKind.DECLARED) {
                error(parameter, "a Provider names the class or interface it provides, as Provider<Engine>");
                return Optional.empty();
            }
            target = declared.getTypeArguments().getFirst();
        }
        return Optional.of(new Point(parameter, target, qualifiers(parameter), provider));
    }

    /** How the container creates each bean, with the bean each parameter receives; empty if any is missing or ambiguous. */
    private Optional<List<BeanCode>> resolve(List<Bean> beans) {
        var code = new ArrayList<BeanCode>();
        var valid = true;
        for (var bean : beans) {
            var arguments = new ArrayList<Argument>();
            for (var point : bean.points()) {
                var matches = matches(beans, point);
                if (matches.size() == 1) {
                    arguments.add(new Argument(matches.getFirst(), point.provider()));
                } else if (matches.isEmpty()) {
                    valid = error(point.parameter(), "no bean of type " + point.target() + qualified(point)
                            + "; a bean is a class annotated @Singleton or with an @Inject constructor, or what a static"
                            + " @Singleton method returns");
                } else {
                    var names = matches.stream().map(i -> beans.get(i).name()).collect(Collectors.joining(", "));
                    valid = error(point.parameter(), "several beans of type " + point.target() + qualified(point) + ": "
                            + names + "; tell them apart with a qualifier such as @Named");
                }
            }
            code.add(new BeanCode(bean.singleton(), List.copyOf(arguments), creator(bean.creator())));
        }
        if (!valid) {
            return Optional.empty();
        }
        return Optional.of(List.copyOf(code));
    }

    /** The constructor or static method creating a bean, as the container calls it. */
    private DirectMethodHandleDesc creator(ExecutableElement creator) {
        var owner = classDesc(creator.getEnclosingElement().asType());
        var parameters = creator.getParameters().stream().map(parameter -> classDesc(parameter.asType())).toList();
        if (creator.getKind() == ElementKind.CONSTRUCTOR) {
            return MethodHandleDesc.ofConstructor(owner, parameters.toArray(ClassDesc[]::new));
        }
        var kind = DirectMethodHandleDesc.Kind.STATIC;
        if (creator.getEnclosingElement().getKind().isInterface()) {
            kind = DirectMethodHandleDesc.Kind.INTERFACE_STATIC;
        }
        return MethodHandleDesc.ofMethod(kind, owner, creator.getSimpleName().toString(),
                MethodTypeDesc.of(classDesc(creator.getReturnType()), parameters));
    }

    /** The indexes of the beans assignable to {@code point}'s type, with exactly its qualifiers. */
    private List<Integer> matches(List<Bean> beans, Point point) {
        var types = processingEnv.getTypeUtils();
        var matches = new ArrayList<Integer>();
        for (int i = 0; i < beans.size(); i++) {
            var candidate = beans.get(i);
            if (candidate.qualifiers().equals(point.qualifiers())
                    && types.isAssignable(candidate.type(), point.target())) {
                matches.add(i);
            }
        }
        return matches;
    }

    private static String qualified(Point point) {
        if (point.qualifiers().isEmpty()) {
            return "";
        }
        return " qualified " + String.join(" ", point.qualifiers());
    }

    /**
     * Reports each cycle of constructors, which no order of creation can satisfy. A Provider is
     * not followed: it creates its bean when asked, which breaks the cycle.
     */
    private boolean hasCycle(List<Bean> beans, List<BeanCode> code) {
        var done = new boolean[beans.size()];
        var found = false;
        for (int i = 0; i < beans.size(); i++) {
            found |= visit(i, beans, code, done, new ArrayList<>());
        }
        return found;
    }

    /** Depth first from {@code bean}; {@code path} holds the beans being created. */
    private boolean visit(int bean, List<Bean> beans, List<BeanCode> code, boolean[] done, List<Integer> path) {
        if (done[bean]) {
            return false;
        }
        if (path.contains(bean)) {
            var cycle = path.subList(path.indexOf(bean), path.size()).stream()
                    .map(i -> beans.get(i).name())
                    .collect(Collectors.joining(" -> "));
            error(beans.get(bean).origin(), "dependency cycle: " + cycle + " -> " + beans.get(bean).name()
                    + "; inject a Provider on one side to break it");
            return true;
        }
        path.add(bean);
        var found = false;
        for (var argument : code.get(bean).arguments()) {
            if (!argument.provider()) {
                found |= visit(argument.bean(), beans, code, done, path);
            }
        }
        path.removeLast();
        done[bean] = true;
        return found;
    }

    private void write(List<Bean> beans, List<BeanCode> code) {
        var className = moduleName + "." + CONTAINER_CLASS;
        var written = new Container(className, beans.stream().map(Bean::name).toList(), beansByType(beans));
        var major = ClassFileFormatVersion.valueOf(processingEnv.getSourceVersion().runtimeVersion()).major();
        var classes = new ContainerWriter(ClassDesc.of(className), major).write(code, written.lookups());
        for (var generated : classes.entrySet()) {
            var errors = ClassFile.of().verify(generated.getValue()).stream().map(VerifyError::getMessage).toList();
            if (!errors.isEmpty()) {
                processingEnv.getMessager().printMessage(Diagnostic.Kind.ERROR,
                        "generated " + generated.getKey() + " does not verify: " + errors);
                return;
            }
        }
        var origins = beans.stream().map(Bean::origin).toArray(Element[]::new);
        for (var generated : classes.entrySet()) {
            try (var out = processingEnv.getFiler().createClassFile(moduleName + "/" + generated.getKey(), origins)
                    .openOutputStream()) {
                out.write(generated.getValue());
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
        container = written;
    }

    /**
     * For each class or interface an unqualified bean is, the indexes of the beans that are one.
     * Types the container cannot name, such as package-private ones or those of packages not
     * exported to the module, are left out, as is Object.
     */
    private SortedMap<String, List<Integer>> beansByType(List<Bean> beans) {
        var byType = new TreeMap<String, List<Integer>>();
        for (int i = 0; i < beans.size(); i++) {
            if (!beans.get(i).qualifiers().isEmpty()) {
                continue;
            }
            var types = new TreeSet<String>();
            collectTypes(beans.get(i).type(), types, new HashSet<>());
            for (var type : types) {
                byType.computeIfAbsent(type, unused -> new ArrayList<>()).add(i);
            }
        }
        byType.replaceAll((type, indexes) -> List.copyOf(indexes));
        return Collections.unmodifiableSortedMap(byType);
    }

    private void collectTypes(TypeMirror type, Set<String> types, Set<Element> visited) {
        var element = (TypeElement) processingEnv.getTypeUtils().asElement(type);
        if (!visited.add(element) || element.getQualifiedName().contentEquals("java.lang.Object")) {
            return;
        }
        if (isAccessible(element) && isVisible(element)) {
            types.add(binaryName(element));
        }
        for (var supertype : processingEnv.getTypeUtils().directSupertypes(type)) {
            collectTypes(supertype, types, visited);
        }
    }

    /** Whether the module compiled reads {@code type}'s package: its own, or exported to it. */
    private boolean isVisible(TypeElement type) {
        var module = processingEnv.getElementUtils().getModuleOf(type);
        if (module == null || module.isUnnamed() || module.getQualifiedName().contentEquals(moduleName)) {
            return true;
        }
        var packageName = processingEnv.getElementUtils().getPackageOf(type).getQualifiedName();
        return ElementFilter.exportsIn(module.getDirectives()).stream()
                .filter(exports -> exports.getPackage().getQualifiedName().contentEquals(packageName))
                .anyMatch(exports -> exports.getTargetModules() == null || exports.getTargetModules().stream()
                        .map(ModuleElement::getQualifiedName)
                        .anyMatch(target -> target.contentEquals(moduleName)));
    }

    private ClassDesc classDesc(TypeMirror type) {
        var erased = processingEnv.getTypeUtils().erasure(type);
        return ClassDesc.of(binaryName((TypeElement) processingEnv.getTypeUtils().asElement(erased)));
    }

    /** The qualifiers on {@code element}, each written with its values, sorted. */
    private SortedSet<String> qualifiers(Element element) {
        var qualifiers = new TreeSet<String>();
        for (var annotation : annotationsAnnotatedWith(element, QUALIFIER)) {
            var values = processingEnv.getElementUtils().getElementValuesWithDefaults(annotation).entrySet().stream()
                    .map(entry -> entry.getKey().getSimpleName() + "=" + entry.getValue())
                    .sorted()
                    .collect(Collectors.joining(", "));
            qualifiers.add("@" + annotation.getAnnotationType().asElement() + "(" + values + ")");
        }
        return Collections.unmodifiableSortedSet(qualifiers);
    }

    private static List<? extends AnnotationMirror> annotationsAnnotatedWith(Element element, String metaAnnotation) {
        return element.getAnnotationMirrors().stream()
                .filter(annotation -> hasAnnotation(annotation.getAnnotationType().asElement(), metaAnnotation))
                .toList();
    }

    private static boolean hasAnnotation(Element element, String annotationType) {
        return element.getAnnotationMirrors().stream()
                .anyMatch(annotation -> isNamed(annotation.getAnnotationType(), annotationType));
    }

    private static boolean isNamed(DeclaredType type, String qualifiedName) {
        return ((TypeElement) type.asElement()).getQualifiedName().contentEquals(qualifiedName);
    }

    private static boolean isAccessible(TypeElement type) {
        Element current = type;
        while (current instanceof TypeElement nested) {
            if (!nested.getModifiers().contains(Modifier.PUBLIC)) {
                return false;
            }
            if (nested.getNestingKind() == NestingKind.MEMBER && !nested.getModifiers().contains(Modifier.STATIC)
                    && nested.getKind() == ElementKind.CLASS) {
                return false;
            }
            current = nested.getEnclosingElement();
        }
        return true;
    }

    private String binaryName(TypeElement type) {
        return processingEnv.getElementUtils().getBinaryName(type).toString();
    }

    /** Reports an error at {@code element}; returns false, so that callers can record a failed check. */
    private boolean error(Element element, String message) {
        processingEnv.getMessager().printMessage(Diagnostic.Kind.ERROR, message, element);
        return false;
    }
}
