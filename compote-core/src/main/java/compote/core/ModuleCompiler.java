package compote.core;

import java.io.IOException;
import java.io.StringWriter;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import javax.tools.JavaCompiler;
import javax.tools.StandardJavaFileManager;

/** Compiles the main sources of one module with a fresh in-process javac task. */
public final class ModuleCompiler {

    /**
     * Compiles the module into {@link ProjectLayout#mainClasses()}, which is emptied first.
     *
     * @param extraProblems problems found before compiling, reported with javac's
     * @throws BuildException if javac reports an error
     */
    public CompileResult compile(ProjectLayout layout, ModuleConfig config, List<Problem> extraProblems) {
        List<Path> sources = layout.mainSources();
        Path classes = layout.mainClasses();
        FileTrees.deleteRecursively(classes);
        List<Problem> problems = new ArrayList<>(extraProblems);
        StringWriter otherOutput = new StringWriter();
        boolean success;
        JavaCompiler compiler = Javac.systemCompiler();
        try (StandardJavaFileManager files = Javac.fileManager(compiler, null)) {
            Files.createDirectories(classes);
            success = compiler.getTask(
                            otherOutput,
                            files,
                            diagnostic -> problems.add(JavacDiagnostics.toProblem(diagnostic)),
                            options(classes),
                            null,
                            files.getJavaFileObjectsFromPaths(sources))
                    .call();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        String other = otherOutput.toString().strip();
        if (!other.isEmpty()) {
            problems.add(new Problem(Problem.Severity.NOTE, null, other));
        }
        if (!success || problems.stream().anyMatch(Problem::isError)) {
            throw new BuildException(problems);
        }
        return new CompileResult(config.name(), classes, sources.size(), problems);
    }

    /** javac options; fixed and ordered, so that the same sources always give the same class files. */
    private static List<String> options(Path classes) {
        List<String> options = new ArrayList<>(Javac.baseOptions());
        options.addAll(List.of("--module-path", CompoteApi.location().toString(), "-d", classes.toString()));
        return options;
    }
}
