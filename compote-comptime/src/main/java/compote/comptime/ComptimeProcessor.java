package compote.comptime;

import com.sun.source.tree.NewClassTree;
import com.sun.source.tree.Tree;
import com.sun.source.tree.VariableTree;
import com.sun.source.util.Trees;
import compote.api.Comptime;
import compote.comptime.evaluator.SupportedValues;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Supplier;
import javax.annotation.processing.AbstractProcessor;
import javax.annotation.processing.RoundEnvironment;
import javax.lang.model.SourceVersion;
import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.VariableElement;
import javax.lang.model.type.ArrayType;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeMirror;
import javax.tools.Diagnostic;

/**
 * Rejects, with file and line, the {@code @Comptime} declarations Compote cannot evaluate: the
 * evaluation after compiling then only meets supported forms.
 */
final class ComptimeProcessor extends AbstractProcessor {

    private final Trees trees;
    private final Set<String> holders = new TreeSet<>();

    ComptimeProcessor(Trees trees) {
        this.trees = trees;
    }

    /** The binary names of the classes declaring {@code @Comptime} members, sorted. */
    List<String> holders() {
        return List.copyOf(holders);
    }

    @Override
    public Set<String> getSupportedAnnotationTypes() {
        return Set.of(Comptime.class.getCanonicalName());
    }

    @Override
    public SourceVersion getSupportedSourceVersion() {
        return SourceVersion.latestSupported();
    }

    @Override
    public boolean process(Set<? extends TypeElement> annotations, RoundEnvironment round) {
        for (var element : round.getElementsAnnotatedWith(Comptime.class)) {
            if (element.getEnclosingElement() instanceof TypeElement holder) {
                holders.add(processingEnv.getElementUtils().getBinaryName(holder).toString());
            }
            switch (element) {
                case ExecutableElement method -> checkMethod(method);
                case VariableElement field -> checkField(field);
                default -> {
                }
            }
        }
        return false;
    }

    private void checkMethod(ExecutableElement method) {
        if (!method.getModifiers().contains(Modifier.STATIC)) {
            error(method, "@Comptime methods must be static");
        } else if (!method.getParameters().isEmpty()) {
            error(method, "@Comptime methods must have no parameters");
        } else if (!isSupported(method.getReturnType())) {
            error(method, "@Comptime values must be " + SupportedValues.DESCRIPTION + ", found: " + method.getReturnType());
        }
    }

    private void checkField(VariableElement field) {
        if (!field.getModifiers().containsAll(Set.of(Modifier.STATIC, Modifier.FINAL))) {
            error(field, "@Comptime fields must be static final");
            return;
        }
        var valueType = suppliedType(field.asType());
        if (valueType.isEmpty()) {
            error(field, "@Comptime fields must be of type " + Supplier.class.getName() + "<T>, found: " + field.asType());
        } else if (!isSupported(valueType.get())) {
            error(field, "@Comptime values must be " + SupportedValues.DESCRIPTION + ", found: " + valueType.get());
        } else if (!hasSupportedInitializer(field)) {
            error(field, "@Comptime fields must be initialized by a lambda, a method reference or an anonymous class");
        }
    }

    /** {@code T} when {@code type} is {@code Supplier<T>}. */
    private static Optional<TypeMirror> suppliedType(TypeMirror type) {
        if (type instanceof DeclaredType declared
                && declared.asElement() instanceof TypeElement element
                && element.getQualifiedName().contentEquals(Supplier.class.getName())
                && declared.getTypeArguments().size() == 1) {
            return Optional.of(declared.getTypeArguments().getFirst());
        }
        return Optional.empty();
    }

    private boolean hasSupportedInitializer(VariableElement field) {
        if (!(trees.getTree(field) instanceof VariableTree variable) || variable.getInitializer() == null) {
            return false;
        }
        var initializer = variable.getInitializer();
        return initializer.getKind() == Tree.Kind.LAMBDA_EXPRESSION
                || initializer.getKind() == Tree.Kind.MEMBER_REFERENCE
                || initializer instanceof NewClassTree created && created.getClassBody() != null;
    }

    private static boolean isSupported(TypeMirror type) {
        if (type.getKind().isPrimitive()) {
            return true;
        }
        if (type instanceof ArrayType array) {
            return isSupported(array.getComponentType());
        }
        return type instanceof DeclaredType declared
                && declared.asElement() instanceof TypeElement element
                && (element.getKind() == ElementKind.ENUM || SupportedValues.CLASS_NAMES.contains(element.getQualifiedName().toString()));
    }

    private void error(Element element, String message) {
        processingEnv.getMessager().printMessage(Diagnostic.Kind.ERROR, message, element);
    }
}
