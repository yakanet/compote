package compote.core.config;

import com.sun.source.tree.AnnotationTree;
import com.sun.source.tree.AssignmentTree;
import com.sun.source.tree.CompilationUnitTree;
import com.sun.source.tree.ExpressionTree;
import com.sun.source.tree.IdentifierTree;
import com.sun.source.tree.LiteralTree;
import com.sun.source.tree.NewArrayTree;
import com.sun.source.tree.RequiresTree;
import com.sun.source.tree.Tree;
import com.sun.source.util.JavacTask;
import com.sun.source.util.SourcePositions;
import com.sun.source.util.Trees;
import compote.api.Dependency;
import compote.api.Extension;
import compote.api.MainClass;
import compote.api.TestDependency;
import compote.core.BuildException;
import compote.core.Compote;
import compote.core.Problem;
import compote.core.SourceLocation;
import compote.core.config.ModuleConfig.Declaration;
import compote.core.config.ModuleConfig.ModuleReference;
import compote.core.config.ModuleConfig.MainClassName;
import compote.core.config.ModuleConfig.Requirement;
import compote.core.internal.Javac;
import compote.core.internal.JavacDiagnostics;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.module.ModuleFinder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import javax.lang.model.SourceVersion;
import javax.tools.DiagnosticCollector;
import javax.tools.JavaFileObject;

/**
 * Reads a module's configuration from its {@code module-info.java}.
 *
 * <p>The file is only parsed, never compiled: types are not resolved, so annotation values must
 * be literals. Annotations are recognized by their name as written, interpreted through the
 * file's imports.
 */
public final class ModuleInfoReader {

    /**
     * What a configuration annotation declares; each one has a repeatable form and its container,
     * and may name a module of the project instead of Maven coordinates.
     */
    private enum Role {
        DEPENDENCY(Dependency.class, Dependency.List.class, false),
        TEST_DEPENDENCY(TestDependency.class, TestDependency.List.class, true),
        EXTENSION(Extension.class, Extension.List.class, true);

        private final String annotation;
        private final String container;
        private final String simpleName;
        private final boolean namesModules;

        Role(Class<?> annotation, Class<?> container, boolean namesModules) {
            this.annotation = annotation.getCanonicalName();
            this.container = container.getCanonicalName();
            this.simpleName = annotation.getSimpleName();
            this.namesModules = namesModules;
        }
    }

    private static final String MAIN_CLASS = MainClass.class.getCanonicalName();
    private static final Set<String> KNOWN_ANNOTATIONS = Stream.concat(
                    Arrays.stream(Role.values()).flatMap(role -> Stream.of(role.annotation, role.container)),
                    Stream.of(MAIN_CLASS))
            .collect(Collectors.toUnmodifiableSet());
    private static final String TEXT_BLOCK_DELIMITER = "\"\"\"";

    public ModuleConfig read(Path moduleInfo) {
        if (!Files.isRegularFile(moduleInfo)) {
            throw new BuildException(Problem.error(SourceLocation.ofFile(moduleInfo),
                    "module descriptor not found: a " + Compote.NAME
                            + " project declares its module in src/main/java/module-info.java"));
        }
        var compiler = Javac.systemCompiler();
        var diagnostics = new DiagnosticCollector<JavaFileObject>();
        try (var files = Javac.fileManager(compiler, diagnostics)) {
            var task = (JavacTask) compiler.getTask(
                    null, files, diagnostics, Javac.baseOptions(), null, files.getJavaFileObjects(moduleInfo));
            var unit = task.parse().iterator().next();
            var syntaxErrors = JavacDiagnostics.errors(diagnostics.getDiagnostics());
            if (!syntaxErrors.isEmpty()) {
                throw new BuildException(syntaxErrors);
            }
            return new UnitReader(moduleInfo, unit, Trees.instance(task).getSourcePositions()).module();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Reads one parsed compilation unit; collects every problem before failing. */
    private static final class UnitReader {

        private final Path file;
        private final CompilationUnitTree unit;
        private final SourcePositions positions;
        private final CharSequence source;
        private final Map<Role, List<Declaration>> declarations = new EnumMap<>(Role.class);
        private final Map<LibraryId, SourceLocation> declared = new HashMap<>();
        private final Map<Role, Map<String, ModuleReference>> moduleReferences = new EnumMap<>(Role.class);
        private final Set<String> testJdkModules = new LinkedHashSet<>();
        private final List<Problem> problems = new ArrayList<>();
        private MainClassName mainClass;

        UnitReader(Path file, CompilationUnitTree unit, SourcePositions positions) throws IOException {
            this.file = file;
            this.unit = unit;
            this.positions = positions;
            this.source = unit.getSourceFile().getCharContent(true);
            for (var role : Role.values()) {
                declarations.put(role, new ArrayList<>());
                moduleReferences.put(role, new LinkedHashMap<>());
            }
        }

        ModuleConfig module() {
            var module = unit.getModule();
            if (module == null) {
                throw new BuildException(Problem.error(SourceLocation.ofFile(file),
                        "no module declaration found in module-info.java"));
            }
            var requires = new ArrayList<Requirement>();
            for (var directive : module.getDirectives()) {
                if (directive instanceof RequiresTree required) {
                    requires.add(new Requirement(
                            required.getModuleName().toString(),
                            required.isStatic(),
                            required.isTransitive(),
                            locationOf(required)));
                }
            }
            for (var annotation : module.getAnnotations()) {
                var type = qualifiedName(annotation.getAnnotationType());
                if (type.equals(MAIN_CLASS)) {
                    readMainClass(annotation);
                }
                for (var role : Role.values()) {
                    if (type.equals(role.annotation)) {
                        readDeclaration(role, annotation);
                    } else if (type.equals(role.container)) {
                        readContainer(role, annotation);
                    }
                }
            }
            if (!problems.isEmpty()) {
                throw new BuildException(problems);
            }
            return new ModuleConfig(module.getName().toString(), locationOf(module), requires,
                    declarations.get(Role.DEPENDENCY), declarations.get(Role.TEST_DEPENDENCY), modules(Role.TEST_DEPENDENCY),
                    List.copyOf(testJdkModules),
                    declarations.get(Role.EXTENSION), modules(Role.EXTENSION),
                    Optional.ofNullable(mainClass));
        }

        private void readMainClass(AnnotationTree annotation) {
            var value = stringValue(annotation, MainClass.class.getSimpleName());
            if (value == null) {
                return;
            }
            var location = locationOf(value);
            var name = (String) value.getValue();
            if (!SourceVersion.isName(name)) {
                problems.add(Problem.error(location, "@MainClass value must be the binary name of a class, found: " + name));
                return;
            }
            if (mainClass != null) {
                problems.add(Problem.error(locationOf(annotation),
                        "@MainClass is already declared on line " + mainClass.location().line()));
                return;
            }
            mainClass = new MainClassName(name, location);
        }

        private void readDeclaration(Role role, AnnotationTree annotation) {
            var value = stringValue(annotation, role.simpleName);
            if (value == null) {
                return;
            }
            var location = locationOf(value);
            var text = (String) value.getValue();
            if (role == Role.TEST_DEPENDENCY && ModuleFinder.ofSystem().find(text).isPresent()) {
                // A module of the JDK running Compote, which also runs the tests.
                testJdkModules.add(text);
                return;
            }
            if (role.namesModules && SourceVersion.isName(text)) {
                declareModule(role, new ModuleReference(text, location));
                return;
            }
            Coordinates coordinates;
            try {
                coordinates = Coordinates.parse(text);
            } catch (IllegalArgumentException e) {
                problems.add(Problem.error(location, e.getMessage()));
                return;
            }
            var unsupported = Coordinates.unsupportedVersion(coordinates.version());
            if (unsupported.isPresent()) {
                problems.add(Problem.error(location, unsupported.get()));
                return;
            }
            declare(role, new Declaration(coordinates, location));
        }

        /** The value of {@code annotation}, a single string literal, or null once the problem is reported. */
        private LiteralTree stringValue(AnnotationTree annotation, String simpleName) {
            var value = singleValue(annotation);
            if (value == null) {
                return null;
            }
            if (!isSingleStringLiteral(value)) {
                problems.add(Problem.error(locationOf(value),
                        "@" + simpleName + " value must be a single string literal, found: " + sourceText(value)));
                return null;
            }
            return (LiteralTree) value;
        }

        private List<ModuleReference> modules(Role role) {
            return new ArrayList<>(moduleReferences.get(role).values());
        }

        private void declareModule(Role role, ModuleReference module) {
            var previous = moduleReferences.get(role).putIfAbsent(module.moduleName(), module);
            if (previous != null) {
                problems.add(Problem.error(module.location(),
                        module.moduleName() + " is already declared on line " + previous.location().line()));
            }
        }

        /** A library is declared once, whatever its role: two declarations would not say which version wins. */
        private void declare(Role role, Declaration declaration) {
            var id = declaration.coordinates().id();
            var previous = declared.putIfAbsent(id, declaration.location());
            if (previous != null) {
                problems.add(Problem.error(declaration.location(), id + " is already declared on line " + previous.line()));
                return;
            }
            declarations.get(role).add(declaration);
        }

        /**
         * javac's parser folds a chain of string literals joined by {@code +} into one literal
         * tree, but not when parentheses or other literals are involved. To apply the same rule
         * to every concatenation, the source text must also be a single literal token.
         */
        private boolean isSingleStringLiteral(ExpressionTree value) {
            return value instanceof LiteralTree literal
                    && literal.getKind() == Tree.Kind.STRING_LITERAL
                    && isSingleStringToken(sourceText(value));
        }

        private static boolean isSingleStringToken(String text) {
            if (text.startsWith(TEXT_BLOCK_DELIMITER)) {
                var closing = indexOfUnescaped(text, TEXT_BLOCK_DELIMITER, TEXT_BLOCK_DELIMITER.length());
                return closing == text.length() - TEXT_BLOCK_DELIMITER.length();
            }
            if (text.startsWith("\"")) {
                return indexOfUnescaped(text, "\"", 1) == text.length() - 1;
            }
            return false;
        }

        private static int indexOfUnescaped(String text, String delimiter, int from) {
            for (int i = from; i < text.length(); i++) {
                if (text.charAt(i) == '\\') {
                    i++;
                } else if (text.startsWith(delimiter, i)) {
                    return i;
                }
            }
            return -1;
        }

        private String sourceText(Tree tree) {
            long start = positions.getStartPosition(unit, tree);
            long end = positions.getEndPosition(unit, tree);
            if (start < 0 || end < start) {
                return tree.toString();
            }
            return source.subSequence((int) start, (int) end).toString();
        }

        private void readContainer(Role role, AnnotationTree annotation) {
            var value = singleValue(annotation);
            if (value == null) {
                return;
            }
            List<? extends ExpressionTree> elements = List.of(value);
            if (value instanceof NewArrayTree array && array.getInitializers() != null) {
                elements = array.getInitializers();
            }
            for (var element : elements) {
                if (element instanceof AnnotationTree nested
                        && qualifiedName(nested.getAnnotationType()).equals(role.annotation)) {
                    readDeclaration(role, nested);
                } else {
                    problems.add(Problem.error(locationOf(element), "@" + role.simpleName + ".List must contain @"
                            + role.simpleName + " annotations, found: " + sourceText(element)));
                }
            }
        }

        /** The value of a single-element annotation, written {@code @A(x)} or {@code @A(value = x)}. */
        private ExpressionTree singleValue(AnnotationTree annotation) {
            var arguments = annotation.getArguments();
            if (arguments.size() != 1) {
                problems.add(Problem.error(locationOf(annotation),
                        "@" + annotation.getAnnotationType() + " takes exactly one value"));
                return null;
            }
            var argument = arguments.getFirst();
            if (!(argument instanceof AssignmentTree assignment)) {
                return argument;
            }
            if (assignment.getVariable() instanceof IdentifierTree name && name.getName().contentEquals("value")) {
                return assignment.getExpression();
            }
            problems.add(Problem.error(locationOf(argument),
                    "@" + annotation.getAnnotationType() + " has no element " + assignment.getVariable()));
            return null;
        }

        /**
         * Interprets an annotation name as written ({@code Dependency}, {@code Dependency.List},
         * {@code compote.api.Dependency}) through the imports of the file.
         */
        private String qualifiedName(Tree type) {
            var written = type.toString();
            var first = firstSegment(written);
            var rest = written.substring(first.length());
            for (var importTree : unit.getImports()) {
                if (importTree.isStatic()) {
                    continue;
                }
                var imported = importTree.getQualifiedIdentifier().toString();
                if (imported.endsWith("." + first)) {
                    return imported + rest;
                }
                if (imported.endsWith(".*")) {
                    var candidate = imported.substring(0, imported.length() - 1) + written;
                    if (KNOWN_ANNOTATIONS.contains(candidate)) {
                        return candidate;
                    }
                }
            }
            return written;
        }

        private static String firstSegment(String name) {
            var dot = name.indexOf('.');
            if (dot < 0) {
                return name;
            }
            return name.substring(0, dot);
        }

        private SourceLocation locationOf(Tree tree) {
            long position = positions.getStartPosition(unit, tree);
            if (position < 0) {
                return SourceLocation.ofFile(file);
            }
            return new SourceLocation(
                    file, unit.getLineMap().getLineNumber(position), unit.getLineMap().getColumnNumber(position));
        }
    }
}
