package compote.core.compile;

import com.sun.source.util.JavacTask;
import compote.api.spi.Compilation;
import compote.api.spi.CompiledModule;
import compote.core.Problem;
import compote.core.SourceLocation;
import compote.core.internal.FileTrees;
import compote.core.internal.Javac;
import compote.core.internal.JavacDiagnostics;
import compote.core.internal.Parallel;
import compote.core.internal.Problems;
import java.io.IOException;
import java.io.StringWriter;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.function.Consumer;
import javax.annotation.processing.Processor;

/** Compiles one module with a fresh in-process javac task. */
public final class ModuleCompiler {

    /** Files copied at once: enough for a disk, far below the open files a process may hold. */
    private static final int CONCURRENT_COPIES = 16;

    /**
     * Compiles {@code spec}, adding javac's diagnostics to {@code problems}. Resources are copied
     * first, so that processors and the actions run once compiled see them. Once compiled, the
     * API of the classes no project source gives, those extensions generate, is written as Java
     * sources into {@code spec.generatedSources()} when present, for IDEs ({@link SourceStubs}).
     *
     * @return the classes with a static main method, sorted by binary name; none when the compilation failed
     */
    public List<String> compile(CompileSpec spec, Problems problems) {
        FileTrees.deleteRecursively(spec.classes());
        copy(spec.resources(), spec.classes());
        var otherOutput = new StringWriter();
        var compiler = Javac.systemCompiler();
        boolean success;
        ExtensionCompilation compilation;
        MainMethods mainMethods;
        Optional<SourceClasses> sourceClasses = Optional.empty();
        // javac reports some diagnostics of module-info.java again in each round of annotation processing.
        var reported = new HashSet<Problem>();
        try (var files = Javac.fileManager(compiler, null)) {
            Files.createDirectories(spec.classes());
            var task = (JavacTask) compiler.getTask(
                    otherOutput,
                    files,
                    diagnostic -> {
                        var problem = JavacDiagnostics.toProblem(diagnostic);
                        if (reported.add(problem)) {
                            problems.add(problem);
                        }
                    },
                    options(spec),
                    null,
                    files.getJavaFileObjectsFromPaths(spec.sources()));
            mainMethods = new MainMethods(task);
            task.addTaskListener(mainMethods);
            // Without extensions, every class comes from a source of the project.
            if (spec.generatedSources().isPresent() && !spec.extensions().isEmpty()) {
                sourceClasses = Optional.of(new SourceClasses(task.getElements(), spec.sources()));
                task.addTaskListener(sourceClasses.get());
            }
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
            // javac's errors already fail the build: one more would only be counted with them.
            if (reported.stream().noneMatch(Problem::isError)) {
                problems.add(Problem.error(null, "compilation failed"));
            }
            return List.of();
        }
        var compiled = new Compiled(spec.moduleName(), spec.classes(), spec.sourceRoot(), spec.runtimeModulePath(), problems);
        compilation.afterCompile().forEach(action -> action.accept(compiled));
        // Elements taken before the task ran: a finished task no longer gives them.
        var stubs = sourceClasses.map(found -> SourceStubs.of(found.generated(spec.classes()).values(), found.elements()))
                .orElseGet(TreeMap::new);
        spec.generatedSources().ifPresent(target -> synchronize(stubs, target));
        return mainMethods.found();
    }

    /**
     * Makes {@code target} hold {@code sources}, keyed by their path there, and nothing else,
     * writing only the files whose content changed: an IDE watching the directory reindexes what
     * changes.
     */
    private static void synchronize(Map<String, String> sources, Path target) {
        try {
            for (var existing : FileTrees.files(target).entrySet()) {
                if (!sources.containsKey(existing.getKey())) {
                    Files.delete(existing.getValue());
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        Parallel.map(List.copyOf(sources.entrySet()), CONCURRENT_COPIES, source -> {
            var file = target.resolve(source.getKey());
            try {
                if (!Files.exists(file) || !Files.readString(file).equals(source.getValue())) {
                    Files.createDirectories(file.getParent());
                    Files.writeString(file, source.getValue());
                }
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            return file;
        });
    }

    /** Copies {@code files}, keyed by their path below {@code target}, on virtual threads, their directories created first. */
    private static void copy(Map<String, Path> files, Path target) {
        var targets = files.keySet().stream().map(target::resolve).toList();
        try {
            for (var directory : targets.stream().map(Path::getParent).distinct().sorted().toList()) {
                Files.createDirectories(directory);
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        Parallel.map(List.copyOf(files.entrySet()), CONCURRENT_COPIES, file -> {
            try {
                return Files.copy(file.getValue(), target.resolve(file.getKey()), StandardCopyOption.REPLACE_EXISTING);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        });
    }

    /** javac options; fixed and ordered, so that the same sources always give the same class files. */
    private static List<String> options(CompileSpec spec) {
        var options = new ArrayList<String>(Javac.baseOptions());
        options.addAll(List.of("--module-path", Javac.path(spec.modulePath()), "-d", spec.classes().toString()));
        spec.patch().ifPresent(patch -> {
            var reads = String.join(",", patch.reads());
            options.addAll(List.of("--patch-module", spec.moduleName() + "=" + spec.sourceRoot(), "--add-modules", reads,
                    "--add-reads", spec.moduleName() + "=" + reads));
        });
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
