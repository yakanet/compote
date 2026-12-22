package compote.core.compile;

import com.sun.source.util.JavacTask;
import compote.api.spi.Compilation;
import compote.api.spi.CompiledModule;
import compote.core.Problem;
import compote.core.SourceLocation;
import compote.core.internal.FileTrees;
import compote.core.internal.Javac;
import compote.core.internal.JavacDiagnostics;
import compote.core.internal.Problems;
import java.io.File;
import java.io.IOException;
import java.io.StringWriter;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import javax.annotation.processing.Processor;

/** Compiles one module with a fresh in-process javac task. */
public final class ModuleCompiler {

    /** Compiles {@code spec}, adding javac's diagnostics to {@code problems}. */
    public void compile(CompileSpec spec, Problems problems) {
        FileTrees.deleteRecursively(spec.classes());
        var otherOutput = new StringWriter();
        var compiler = Javac.systemCompiler();
        boolean success;
        ExtensionCompilation compilation;
        try (var files = Javac.fileManager(compiler, null)) {
            Files.createDirectories(spec.classes());
            var task = (JavacTask) compiler.getTask(
                    otherOutput,
                    files,
                    diagnostic -> problems.add(JavacDiagnostics.toProblem(diagnostic)),
                    options(spec),
                    null,
                    files.getJavaFileObjectsFromPaths(spec.sources()));
            compilation = new ExtensionCompilation(spec.moduleName(), task, new ArrayList<>(), new ArrayList<>());
            spec.extensions().forEach(extension -> extension.install(compilation));
            // An explicit list, even empty, turns off processor discovery on the module path.
            task.setProcessors(compilation.processors());
            success = task.call();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        var other = otherOutput.toString().strip();
        if (!other.isEmpty()) {
            problems.add(Problem.note(null, other));
        }
        if (!success) {
            problems.add(Problem.error(null, "compilation failed"));
            return;
        }
        var compiled = new Compiled(spec.moduleName(), spec.classes(), spec.sourceRoot(), spec.runtimeModulePath(), problems);
        compilation.afterCompile().forEach(action -> action.accept(compiled));
    }

    /** javac options; fixed and ordered, so that the same sources always give the same class files. */
    private static List<String> options(CompileSpec spec) {
        var options = new ArrayList<String>(Javac.baseOptions());
        var modulePath = spec.modulePath().stream().map(Path::toString).collect(Collectors.joining(File.pathSeparator));
        options.addAll(List.of("--module-path", modulePath, "-d", spec.classes().toString()));
        return options;
    }

    /**
     * What the extensions of one compilation see; collects their processors, for the task's single
     * list, and what they run once the module is compiled.
     */
    private record ExtensionCompilation(String moduleName, JavacTask task, List<Processor> processors,
                                        List<Consumer<CompiledModule>> afterCompile) implements Compilation {

        @Override
        public void addProcessor(Processor processor) {
            processors.add(processor);
        }

        @Override
        public void whenCompiled(Consumer<CompiledModule> action) {
            afterCompile.add(action);
        }
    }

    /** The compiled module, as extensions working on its class files see it; their problems join the build's. */
    private record Compiled(String moduleName, Path classes, Path sources, List<Path> runtimeModulePath,
                            Problems problems) implements CompiledModule {

        @Override
        public void error(Path file, long line, String message) {
            problems.add(Problem.error(new SourceLocation(file, line, 0), message));
        }

        @Override
        public void note(String message) {
            problems.add(Problem.note(null, message));
        }
    }
}
