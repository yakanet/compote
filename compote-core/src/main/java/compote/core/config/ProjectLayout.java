package compote.core.config;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * Where things are in a project. The layout is Maven's, so that Compote and Maven can build the
 * same sources; the output goes to {@code build/} so that the two never clean each other's files.
 */
public record ProjectLayout(Path root) {

    public ProjectLayout {
        root = root.toAbsolutePath().normalize();
    }

    public Path mainJava() {
        return root.resolve("src/main/java");
    }

    public Path moduleInfo() {
        return mainJava().resolve("module-info.java");
    }

    public Path buildDir() {
        return root.resolve("build");
    }

    public Path mainClasses() {
        return buildDir().resolve("classes");
    }

    /** The Java sources of the main source set, sorted so that every build sees the same order. */
    public List<Path> mainSources() {
        try (var files = Files.find(mainJava(), Integer.MAX_VALUE,
                (file, attributes) -> attributes.isRegularFile() && file.getFileName().toString().endsWith(".java"))) {
            return files.sorted().toList();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
