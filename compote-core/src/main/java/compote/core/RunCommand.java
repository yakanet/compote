package compote.core;

import compote.core.internal.Javac;
import compote.core.internal.Parallel;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.Executors;

/**
 * The command running a module in a JVM of its own.
 *
 * @param command   the program and its arguments
 * @param directory where it runs, or empty for Compote's own working directory
 */
public record RunCommand(List<String> command, Optional<Path> directory) {

    public RunCommand {
        command = List.copyOf(command);
    }

    public RunCommand(List<String> command) {
        this(command, Optional.empty());
    }

    /** The same command, run in {@code directory}. */
    public RunCommand in(Path directory) {
        return new RunCommand(command, Optional.of(directory));
    }

    /**
     * {@code java --module-path <modulePath> <arguments>}, with the java launcher of the JDK
     * running Compote.
     */
    public static RunCommand onModulePath(List<Path> modulePath, List<String> arguments) {
        var command = new ArrayList<String>();
        command.add(Path.of(System.getProperty("java.home"), "bin", "java").toString());
        command.addAll(List.of("--module-path", Javac.path(modulePath)));
        command.addAll(arguments);
        return new RunCommand(command);
    }

    /**
     * Runs the command on Compote's own standard streams, waiting for it on a virtual thread, as
     * every I/O in Compote.
     *
     * @return its exit code
     */
    public int start() {
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var process = new ProcessBuilder(command).inheritIO();
            directory.ifPresent(dir -> process.directory(dir.toFile()));
            return Parallel.join(executor.submit(() -> process.start().waitFor()));
        }
    }
}
