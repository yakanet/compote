package compote.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import compote.core.internal.Javac;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.stream.Collectors;

/** Compiles library jars and runs programs for tests. */
public final class TestJava {

    private TestJava() {
    }

    /** Runs {@code module/mainClass} in a separate JVM and returns its standard output, lines joined. */
    public static String run(List<Path> modulePath, String moduleAndMainClass) {
        var java = Path.of(System.getProperty("java.home"), "bin", "java");
        return run(List.of(java.toString(), "--module-path", joined(modulePath), "-m", moduleAndMainClass));
    }

    /** Runs {@code command}, which must exit with 0, and returns its standard output, lines joined. */
    public static String run(List<String> command) {
        try {
            var process = new ProcessBuilder(command)
                    .redirectErrorStream(true)
                    .start();
            var output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            assertTrue(process.waitFor(60, TimeUnit.SECONDS), "process timed out");
            assertEquals(0, process.exitValue(), output);
            return output.lines()
                    .filter(line -> !line.startsWith("Picked up JAVA_TOOL_OPTIONS"))
                    .collect(Collectors.joining("\n"));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    /** Compiles {@code sources} (relative path to content, module-info.java included) into a jar. */
    public static byte[] moduleJar(Path workDir, Map<String, String> sources) {
        return moduleJar(workDir, List.of(), sources);
    }

    /** Compiles {@code sources} against the jars and directories of {@code modulePath} into a jar. */
    public static byte[] moduleJar(Path workDir, List<Path> modulePath, Map<String, String> sources) {
        try {
            var src = workDir.resolve("src");
            var classes = workDir.resolve("classes");
            var files = new ArrayList<Path>();
            for (var source : sources.entrySet()) {
                var file = src.resolve(source.getKey());
                Files.createDirectories(file.getParent());
                Files.writeString(file, source.getValue());
                files.add(file);
            }
            var compiler = Javac.systemCompiler();
            var arguments = new ArrayList<String>(List.of("-d", classes.toString()));
            if (!modulePath.isEmpty()) {
                arguments.addAll(List.of("--module-path", joined(modulePath)));
            }
            files.forEach(file -> arguments.add(file.toString()));
            assertEquals(0, compiler.run(null, null, null, arguments.toArray(String[]::new)), "library compilation failed");
            var bytes = new ByteArrayOutputStream();
            try (var jar = new JarOutputStream(bytes); var walk = Files.walk(classes)) {
                for (var file : walk.filter(Files::isRegularFile).sorted().toList()) {
                    jar.putNextEntry(new JarEntry(classes.relativize(file).toString().replace(File.separatorChar, '/')));
                    jar.write(Files.readAllBytes(file));
                    jar.closeEntry();
                }
            }
            return bytes.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static String joined(List<Path> modulePath) {
        return modulePath.stream().map(Path::toString).collect(Collectors.joining(File.pathSeparator));
    }
}
