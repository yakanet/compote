package compote.core.archive;

import compote.core.internal.FileTrees;
import compote.core.internal.Parallel;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * An application as a folder: {@code lib/} with every module as a jar, as it is, and
 * {@code bin/<module>}, a script running {@code java --module-path lib -m module/main}. Nothing is
 * merged, so module descriptors, signatures and services stay intact.
 *
 * @param root          the folder, replaced when written
 * @param moduleAndMain the module to run and its main class, as {@code java -m} takes them
 */
public record Distribution(Path root, String moduleAndMain) {

    /** Jars copied at once: local files block their carrier thread and hold file descriptors. */
    private static final int CONCURRENT_COPIES = 16;

    private static final String LAUNCHER = """
            #!/bin/sh
            # Runs the application with the modules of ../lib; JAVA_OPTS adds options to the JVM.
            dir=$(cd "$(dirname "$0")/.." && pwd)
            java_cmd=java
            if [ -n "${JAVA_HOME:-}" ]; then
              java_cmd="$JAVA_HOME/bin/java"
            fi
            exec "$java_cmd" ${JAVA_OPTS:-} --module-path "$dir/lib" -m %s "$@"
            """;

    /** Writes the folder with {@code jars}, whose file names differ. */
    public void write(List<Path> jars) {
        FileTrees.deleteRecursively(root);
        var lib = root.resolve("lib");
        var script = root.resolve("bin").resolve(moduleAndMain.substring(0, moduleAndMain.indexOf('/')));
        try {
            Files.createDirectories(lib);
            Files.createDirectories(script.getParent());
            Parallel.map(jars, CONCURRENT_COPIES, jar -> copy(jar, lib.resolve(jar.getFileName())));
            Files.writeString(script, LAUNCHER.formatted(moduleAndMain));
            script.toFile().setExecutable(true, false);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static Path copy(Path source, Path target) {
        try {
            return Files.copy(source, target);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
