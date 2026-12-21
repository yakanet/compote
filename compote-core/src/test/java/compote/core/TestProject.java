package compote.core;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;

/** A small project written into a temporary directory by a test. */
final class TestProject {

    private final Path root;

    TestProject(Path root) {
        this.root = root;
    }

    Path root() {
        return root;
    }

    TestProject file(String relativePath, String content) {
        Path file = root.resolve(relativePath);
        try {
            Files.createDirectories(file.getParent());
            Files.writeString(file, content);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return this;
    }

    TestProject moduleInfo(String content) {
        return file(root.relativize(moduleInfoPath()).toString(), content);
    }

    Path moduleInfoPath() {
        return new ProjectLayout(root).moduleInfo();
    }
}
