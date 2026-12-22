package compote.comptime;

import com.sun.source.tree.CompilationUnitTree;
import com.sun.source.tree.MethodTree;
import com.sun.source.tree.NewClassTree;
import com.sun.source.tree.Tree;
import com.sun.source.tree.VariableTree;
import com.sun.source.util.Trees;
import compote.api.Comptime;
import compote.comptime.evaluator.SupportedValues;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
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
    private final List<Declaration> declarations = new ArrayList<>();

    ComptimeProcessor(Trees trees) {
        this.trees = trees;
    }

    /** The {@code @Comptime} members met, with their position. */
    List<Declaration> declarations() {
        return List.copyOf(declarations);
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
                declarations.add(declaration(holder, element));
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

    /** The member and the line of its name, as javac reports problems on declarations. */
    private Declaration declaration(TypeElement holder, Element member) {
        var path = trees.getPath(member);
        var unit = path.getCompilationUnit();
        var name = member.getSimpleName().toString();
        return new Declaration(processingEnv.getElementUtils().getBinaryName(holder).toString(), name,
                Path.of(unit.getSourceFile().toUri()), unit.getLineMap().getLineNumber(namePosition(unit, path.getLeaf(), name)));
    }

    /** The name follows the type of a method or a field: the first occurrence of it after the type. */
    private long namePosition(CompilationUnitTree unit, Tree declaration, String name) {
        var positions = trees.getSourcePositions();
        var type = switch (declaration) {
            case MethodTree method -> method.getReturnType();
            case VariableTree variable -> variable.getType();
            default -> null;
        };
        if (type == null) {
            return positions.getStartPosition(unit, declaration);
        }
        var index = sourceText(unit).indexOf(name, (int) positions.getEndPosition(unit, type));
        if (index < 0) {
            return positions.getStartPosition(unit, type);
        }
        return index;
    }

    /** The source of {@code unit}, empty if it cannot be read again: problems then point at the type. */
    private static String sourceText(CompilationUnitTree unit) {
        try {
            return unit.getSourceFile().getCharContent(true).toString();
        } catch (IOException e) {
            return "";
        }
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
        return isSupported(type, new HashSet<>());
    }

    /** {@code records} holds the records being checked, so that a record reached again is not checked twice. */
    private static boolean isSupported(TypeMirror type, Set<String> records) {
        if (type.getKind().isPrimitive() || isKey(type)) {
            return true;
        }
        if (type instanceof ArrayType array) {
            return isSupported(array.getComponentType(), records);
        }
        if (!(type instanceof DeclaredType declared) || !(declared.asElement() instanceof TypeElement element)) {
            return false;
        }
        var arguments = declared.getTypeArguments();
        return switch (element.getQualifiedName().toString()) {
            case "java.util.List" -> arguments.size() == 1 && isSupported(arguments.getFirst(), records);
            case "java.util.Set" -> arguments.size() == 1 && isKey(arguments.getFirst());
            case "java.util.Map" -> arguments.size() == 2 && isKey(arguments.getFirst()) && isSupported(arguments.get(1), records);
            default -> element.getKind() == ElementKind.RECORD
                    && (!records.add(element.getQualifiedName().toString())
                            || element.getRecordComponents().stream().allMatch(component -> isSupported(component.asType(), records)));
        };
    }

    /** Boxes, String, Class and enums: the scalars, which also serve as set elements and map keys. */
    private static boolean isKey(TypeMirror type) {
        return type instanceof DeclaredType declared
                && declared.asElement() instanceof TypeElement element
                && (element.getKind() == ElementKind.ENUM || SupportedValues.SCALAR_CLASSES.contains(element.getQualifiedName().toString()));
    }

    private void error(Element element, String message) {
        processingEnv.getMessager().printMessage(Diagnostic.Kind.ERROR, message, element);
    }
}
