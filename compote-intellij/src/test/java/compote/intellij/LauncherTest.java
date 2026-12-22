package compote.intellij;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class LauncherTest {

    @TempDir
    Path dir;

    @Test
    void acceptsOnlyAnAbsoluteExecutableFile() throws IOException {
        var launcher = Files.writeString(dir.resolve("compote"), "#!/bin/sh\n");
        assertFalse(Launcher.isLauncher(launcher), "not executable yet");

        Files.setPosixFilePermissions(launcher, PosixFilePermissions.fromString("rwxr-xr-x"));

        assertTrue(Launcher.isLauncher(launcher));
        assertFalse(Launcher.isLauncher(dir), "a directory, executable for the file system");
        assertFalse(Launcher.isLauncher(Path.of("..")), "what was typed in the first version's text field");
    }
}
