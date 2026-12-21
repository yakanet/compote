package compote.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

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
import java.util.stream.Stream;
import javax.tools.JavaCompiler;

/** Compiles library jars and runs programs for tests. */
public final class TestJava {

    private TestJava() {
    }

    /** Runs {@code module/mainClass} in a separate JVM and returns its standard output, lines joined. */
    public static String run(List<Path> modulePath, String moduleAndMainClass) {
        Path java = Path.of(System.getProperty("java.home"), "bin", "java");
        String path = joined(modulePath);
        try {
            Process process = new ProcessBuilder(List.of(java.toString(), "--module-path", path, "-m", moduleAndMainClass))
                    .redirectErrorStream(true)
                    .start();
            String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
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
            Path src = workDir.resolve("src");
            Path classes = workDir.resolve("classes");
            List<Path> files = new ArrayList<>();
            for (Map.Entry<String, String> source : sources.entrySet()) {
                Path file = src.resolve(source.getKey());
                Files.createDirectories(file.getParent());
                Files.writeString(file, source.getValue());
                files.add(file);
            }
            JavaCompiler compiler = Javac.systemCompiler();
            List<String> arguments = new ArrayList<>(List.of("-d", classes.toString()));
            if (!modulePath.isEmpty()) {
                arguments.addAll(List.of("--module-path", joined(modulePath)));
            }
            files.forEach(file -> arguments.add(file.toString()));
            assertEquals(0, compiler.run(null, null, null, arguments.toArray(String[]::new)), "library compilation failed");
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            try (JarOutputStream jar = new JarOutputStream(bytes); Stream<Path> walk = Files.walk(classes)) {
                for (Path file : walk.filter(Files::isRegularFile).sorted().toList()) {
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
