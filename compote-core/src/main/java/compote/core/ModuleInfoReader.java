package compote.core;

import com.sun.source.tree.AnnotationTree;
import com.sun.source.tree.AssignmentTree;
import com.sun.source.tree.CompilationUnitTree;
import com.sun.source.tree.ExpressionTree;
import com.sun.source.tree.IdentifierTree;
import com.sun.source.tree.ImportTree;
import com.sun.source.tree.LiteralTree;
import com.sun.source.tree.ModuleTree;
import com.sun.source.tree.NewArrayTree;
import com.sun.source.tree.RequiresTree;
import com.sun.source.tree.Tree;
import com.sun.source.util.JavacTask;
import com.sun.source.util.SourcePositions;
import com.sun.source.util.Trees;
import compote.api.Dependency;
import compote.core.ModuleConfig.DeclaredDependency;
import compote.core.ModuleConfig.Requirement;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import javax.tools.DiagnosticCollector;
import javax.tools.JavaCompiler;
import javax.tools.JavaFileObject;
import javax.tools.StandardJavaFileManager;

/**
 * Reads a module's configuration from its {@code module-info.java}.
 *
 * <p>The file is only parsed, never compiled: types are not resolved, so annotation values must
 * be literals. Annotations are recognized by their name as written, interpreted through the
 * file's imports.
 */
public final class ModuleInfoReader {

    private static final String DEPENDENCY = Dependency.class.getCanonicalName();
    private static final String DEPENDENCY_LIST = Dependency.List.class.getCanonicalName();
    private static final Set<String> KNOWN_ANNOTATIONS = Set.of(DEPENDENCY, DEPENDENCY_LIST);
    private static final String TEXT_BLOCK_DELIMITER = "\"\"\"";

    public ModuleConfig read(Path moduleInfo) {
        if (!Files.isRegularFile(moduleInfo)) {
            throw new BuildException(Problem.error(SourceLocation.ofFile(moduleInfo),
                    "module descriptor not found: a " + Compote.NAME
                            + " project declares its module in src/main/java/module-info.java"));
        }
        JavaCompiler compiler = Javac.systemCompiler();
        DiagnosticCollector<JavaFileObject> diagnostics = new DiagnosticCollector<>();
        try (StandardJavaFileManager files = Javac.fileManager(compiler, diagnostics)) {
            JavacTask task = (JavacTask) compiler.getTask(
                    null, files, diagnostics, Javac.baseOptions(), null, files.getJavaFileObjects(moduleInfo));
            CompilationUnitTree unit = task.parse().iterator().next();
            List<Problem> syntaxErrors = JavacDiagnostics.errors(diagnostics.getDiagnostics());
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
        private final List<DeclaredDependency> dependencies = new ArrayList<>();
        private final List<Problem> problems = new ArrayList<>();

        UnitReader(Path file, CompilationUnitTree unit, SourcePositions positions) throws IOException {
            this.file = file;
            this.unit = unit;
            this.positions = positions;
            this.source = unit.getSourceFile().getCharContent(true);
        }

        ModuleConfig module() {
            ModuleTree module = unit.getModule();
            if (module == null) {
                throw new BuildException(Problem.error(SourceLocation.ofFile(file),
                        "no module declaration found in module-info.java"));
            }
            List<Requirement> requires = new ArrayList<>();
            for (var directive : module.getDirectives()) {
                if (directive instanceof RequiresTree required) {
                    requires.add(new Requirement(
                            required.getModuleName().toString(),
                            required.isStatic(),
                            required.isTransitive(),
                            locationOf(required)));
                }
            }
            for (AnnotationTree annotation : module.getAnnotations()) {
                String type = qualifiedName(annotation.getAnnotationType());
                if (type.equals(DEPENDENCY)) {
                    readDependency(annotation);
                } else if (type.equals(DEPENDENCY_LIST)) {
                    readDependencyList(annotation);
                }
            }
            if (!problems.isEmpty()) {
                throw new BuildException(problems);
            }
            return new ModuleConfig(module.getName().toString(), locationOf(module), requires, dependencies);
        }

        private void readDependency(AnnotationTree annotation) {
            ExpressionTree value = singleValue(annotation);
            if (value == null) {
                return;
            }
            if (isSingleStringLiteral(value)) {
                dependencies.add(new DeclaredDependency((String) ((LiteralTree) value).getValue(), locationOf(value)));
            } else {
                problems.add(Problem.error(locationOf(value),
                        "@Dependency value must be a single string literal, found: " + sourceText(value)));
            }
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
                int closing = indexOfUnescaped(text, TEXT_BLOCK_DELIMITER, TEXT_BLOCK_DELIMITER.length());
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

        private void readDependencyList(AnnotationTree annotation) {
            ExpressionTree value = singleValue(annotation);
            if (value == null) {
                return;
            }
            List<? extends ExpressionTree> elements = List.of(value);
            if (value instanceof NewArrayTree array && array.getInitializers() != null) {
                elements = array.getInitializers();
            }
            for (ExpressionTree element : elements) {
                if (element instanceof AnnotationTree nested
                        && qualifiedName(nested.getAnnotationType()).equals(DEPENDENCY)) {
                    readDependency(nested);
                } else {
                    problems.add(Problem.error(locationOf(element),
                            "@Dependency.List must contain @Dependency annotations, found: " + sourceText(element)));
                }
            }
        }

        /** The value of a single-element annotation, written {@code @A(x)} or {@code @A(value = x)}. */
        private ExpressionTree singleValue(AnnotationTree annotation) {
            List<? extends ExpressionTree> arguments = annotation.getArguments();
            if (arguments.size() != 1) {
                problems.add(Problem.error(locationOf(annotation),
                        "@" + annotation.getAnnotationType() + " takes exactly one value"));
                return null;
            }
            ExpressionTree argument = arguments.getFirst();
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
            String written = type.toString();
            String first = firstSegment(written);
            String rest = written.substring(first.length());
            for (ImportTree importTree : unit.getImports()) {
                if (importTree.isStatic()) {
                    continue;
                }
                String imported = importTree.getQualifiedIdentifier().toString();
                if (imported.endsWith("." + first)) {
                    return imported + rest;
                }
                if (imported.endsWith(".*")) {
                    String candidate = imported.substring(0, imported.length() - 1) + written;
                    if (KNOWN_ANNOTATIONS.contains(candidate)) {
                        return candidate;
                    }
                }
            }
            return written;
        }

        private static String firstSegment(String name) {
            int dot = name.indexOf('.');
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
