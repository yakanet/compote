package compote.comptime;

import compote.api.spi.CompiledModule;
import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.module.ModuleFinder;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.stream.Collectors;

/**
 * Runs {@link compote.comptime.evaluator.Evaluator} in a separate JVM, with the module's runtime
 * module path, the evaluator on the class path and every package of the module opened to it; then
 * turns its report into problems.
 *
 * @param module       the compiled module
 * @param declarations the {@code @Comptime} members, to evaluate and to locate problems
 */
record ComptimeEvaluation(CompiledModule module, List<Declaration> declarations) {

    ComptimeEvaluation {
        declarations = List.copyOf(declarations);
    }

    void run() {
        if (declarations.isEmpty()) {
            return;
        }
        var report = module.classes().resolveSibling("comptime-report.txt");
        var output = execute(command(report));
        try {
            if (output.exitCode() != 0 || !Files.isRegularFile(report)) {
                module.error(module.sources(), 0, "@Comptime evaluation failed (exit code " + output.exitCode() + "): "
                        + output.text());
                return;
            }
            if (!output.text().isBlank()) {
                module.note("@Comptime output:\n" + output.text().strip());
            }
            for (var line : Files.readAllLines(report)) {
                var fields = line.split("\t", 3);
                var declaration = declarations.stream()
                        .filter(candidate -> candidate.holder().equals(fields[0]) && candidate.member().equals(fields[1]))
                        .findFirst();
                module.error(declaration.map(Declaration::file).orElse(module.sources()),
                        declaration.map(Declaration::line).orElse(0L), fields[2]);
            }
            Files.delete(report);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private List<String> command(Path report) {
        var command = new ArrayList<String>();
        command.add(Path.of(System.getProperty("java.home"), "bin", "java").toString());
        command.addAll(List.of("--module-path", module.runtimeModulePath().stream().map(Path::toString)
                .collect(Collectors.joining(File.pathSeparator))));
        command.addAll(List.of("--add-modules", module.moduleName()));
        packages().forEach(pkg -> command.addAll(List.of("--add-opens", module.moduleName() + "/" + pkg + "=ALL-UNNAMED")));
        command.addAll(List.of("-cp", evaluatorLocation().toString(), compote.comptime.evaluator.Evaluator.class.getName()));
        command.addAll(List.of(module.classes().toString(), module.moduleName(), report.toString()));
        declarations.stream().map(Declaration::holder).distinct().sorted().forEach(command::add);
        return command;
    }

    /**
     * Every package of the module, sorted: values may be records of any package, which the
     * evaluator reads and builds through their private members.
     */
    private List<String> packages() {
        return ModuleFinder.of(module.classes()).find(module.moduleName()).orElseThrow()
                .descriptor().packages().stream().sorted().toList();
    }

    /** The evaluator ships in this module's jar or directory. */
    private static Path evaluatorLocation() {
        try {
            return Path.of(ComptimeEvaluation.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        } catch (URISyntaxException e) {
            throw new IllegalStateException("cannot locate " + ComptimeEvaluation.class.getModule().getName(), e);
        }
    }

    /** What the evaluator printed, standard output and error merged, and how it exited. */
    private record Output(int exitCode, String text) {
    }

    /** Runs the evaluator, waiting for it on a virtual thread, as every I/O in Compote. */
    private static Output execute(List<String> command) {
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            return executor.submit(() -> {
                var process = new ProcessBuilder(command).redirectErrorStream(true).start();
                var text = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
                return new Output(process.waitFor(), withoutLauncherNotices(text));
            }).get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrupted", e);
        } catch (ExecutionException e) {
            throw new IllegalStateException("cannot run the @Comptime evaluator", e.getCause());
        }
    }

    /** The JVM announces the options it takes from the environment; that is not the evaluator's output. */
    private static String withoutLauncherNotices(String text) {
        return text.lines()
                .filter(line -> !line.startsWith("Picked up JAVA_TOOL_OPTIONS:") && !line.startsWith("NOTE: Picked up JDK_JAVA_OPTIONS:"))
                .collect(Collectors.joining("\n"));
    }
}
