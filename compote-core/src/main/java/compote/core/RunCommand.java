package compote.core;

import compote.core.internal.Parallel;
import java.util.List;
import java.util.concurrent.Executors;

/**
 * The command running a module in a JVM of its own.
 *
 * @param command the program and its arguments
 */
public record RunCommand(List<String> command) {

    public RunCommand {
        command = List.copyOf(command);
    }

    /**
     * Runs the command on Compote's own standard streams, waiting for it on a virtual thread, as
     * every I/O in Compote.
     *
     * @return its exit code
     */
    public int start() {
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            return Parallel.join(executor.submit(() -> new ProcessBuilder(command).inheritIO().start().waitFor()));
        }
    }
}
