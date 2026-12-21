package compote.core;

import com.sun.source.util.JavacTask;
import java.io.File;
import java.io.IOException;
import java.io.StringWriter;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;
import javax.tools.JavaCompiler;
import javax.tools.StandardJavaFileManager;

/** Compiles one module with a fresh in-process javac task. */
public final class ModuleCompiler {

    /** Compiles {@code spec}, adding javac's diagnostics to {@code problems}. */
    public void compile(CompileSpec spec, Problems problems) {
        FileTrees.deleteRecursively(spec.classes());
        StringWriter otherOutput = new StringWriter();
        JavaCompiler compiler = Javac.systemCompiler();
        boolean success;
        try (StandardJavaFileManager files = Javac.fileManager(compiler, null)) {
            Files.createDirectories(spec.classes());
            JavacTask task = (JavacTask) compiler.getTask(
                    otherOutput,
                    files,
                    diagnostic -> problems.add(JavacDiagnostics.toProblem(diagnostic)),
                    options(spec),
                    null,
                    files.getJavaFileObjectsFromPaths(spec.sources()));
            // An explicit list, even empty, turns off processor discovery on the module path.
            task.setProcessors(spec.processors());
            success = task.call();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        String other = otherOutput.toString().strip();
        if (!other.isEmpty()) {
            problems.add(new Problem(Problem.Severity.NOTE, null, other));
        }
        if (!success) {
            problems.add(Problem.error(null, "compilation failed"));
        }
    }

    /** javac options; fixed and ordered, so that the same sources always give the same class files. */
    private static List<String> options(CompileSpec spec) {
        List<String> options = new ArrayList<>(Javac.baseOptions());
        String modulePath = spec.modulePath().stream().map(Path::toString).collect(Collectors.joining(File.pathSeparator));
        options.addAll(List.of("--module-path", modulePath, "-d", spec.classes().toString()));
        return options;
    }
}
