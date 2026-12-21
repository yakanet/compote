package compote.core;

import compote.core.config.ProjectLayout;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;

/** A small project written into a temporary directory by a test. */
public record TestProject(Path root) {

    TestProject file(String relativePath, String content) {
        var file = root.resolve(relativePath);
        try {
            Files.createDirectories(file.getParent());
            Files.writeString(file, content);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return this;
    }

    public TestProject moduleInfo(String content) {
        return file(root.relativize(moduleInfoPath()).toString(), content);
    }

    public Path moduleInfoPath() {
        return new ProjectLayout(root).moduleInfo();
    }
}
