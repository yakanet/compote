package compote.comptime;

import compote.api.spi.CompiledModule;
import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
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
 * module path, the evaluator on the class path and the packages of the holders opened to it; then
 * turns its report into problems.
 *
 * @param module  the compiled module
 * @param holders the binary names of the classes declaring {@code @Comptime} members, sorted
 */
record ComptimeEvaluation(CompiledModule module, List<String> holders) {

    ComptimeEvaluation {
        holders = List.copyOf(holders);
    }

    void run() {
        if (holders.isEmpty()) {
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
                module.error(module.sources().resolve(fields[0]), Long.parseLong(fields[1]), fields[2]);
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
        holders.stream().map(holder -> holder.substring(0, holder.lastIndexOf('.'))).distinct()
                .forEach(pkg -> command.addAll(List.of("--add-opens", module.moduleName() + "/" + pkg + "=ALL-UNNAMED")));
        command.addAll(List.of("-cp", evaluatorLocation().toString(), compote.comptime.evaluator.Evaluator.class.getName()));
        command.addAll(List.of(module.classes().toString(), module.moduleName(), report.toString()));
        command.addAll(holders);
        return command;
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
