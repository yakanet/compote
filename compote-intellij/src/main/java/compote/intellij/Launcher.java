package compote.intellij;

import com.intellij.execution.configurations.PathEnvironmentVariableUtil;
import com.intellij.ide.util.PropertiesComponent;
import com.intellij.openapi.fileChooser.FileChooser;
import com.intellij.openapi.fileChooser.FileChooserDescriptorFactory;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.Messages;
import com.intellij.openapi.vfs.LocalFileSystem;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;

/**
 * Finds the {@code compote} launcher to run: the one chosen in Settings | Tools | Compote, else a
 * {@code bin/compote} in the project directory or one of its parents (a Compote checkout and its
 * examples), else {@code compote} on the PATH.
 */
final class Launcher {

    private static final String CHOSEN_KEY = "compote.executable";

    /** What to do when no launcher is found. */
    static final String MISSING = "No compote launcher found: choose one in Settings | Tools | Compote";

    private Launcher() {
    }

    static Optional<Path> find(Project project) {
        return chosen().or(() -> above(Path.of(project.getBasePath())))
                .or(() -> Optional.ofNullable(PathEnvironmentVariableUtil.findFirst("compote")).filter(Launcher::isLauncher));
    }

    /** The launcher chosen in the settings, when it is still one. */
    static Optional<Path> chosen() {
        return Optional.ofNullable(PropertiesComponent.getInstance().getValue(CHOSEN_KEY)).map(Path::of)
                .filter(Launcher::isLauncher);
    }

    /**
     * Whether {@code path} can be run: an absolute path to an executable regular file. A
     * directory is "executable" for the file system, which only means it can be entered.
     */
    static boolean isLauncher(Path path) {
        return path.isAbsolute() && Files.isRegularFile(path) && Files.isExecutable(path);
    }

    /** The launcher text of the settings page, empty for none. */
    static String chosenText() {
        return PropertiesComponent.getInstance().getValue(CHOSEN_KEY, "");
    }

    static void choose(String path) {
        PropertiesComponent.getInstance().setValue(CHOSEN_KEY, path.strip(), "");
    }

    private static Optional<Path> above(Path directory) {
        for (var candidate = directory; candidate != null; candidate = candidate.getParent()) {
            var launcher = candidate.resolve("bin").resolve("compote");
            if (isLauncher(launcher)) {
                return Optional.of(launcher);
            }
        }
        return Optional.empty();
    }

    /** Asks for the launcher with a file chooser, and keeps the choice; on the event dispatch thread. */
    static Optional<Path> ask(Project project) {
        var descriptor = FileChooserDescriptorFactory.singleFile().withTitle("Compote Launcher")
                .withDescription("No compote launcher found in the settings, above the project or on the PATH:"
                        + " choose bin/compote of a Compote checkout or distribution.");
        var start = LocalFileSystem.getInstance().findFileByNioFile(Path.of(project.getBasePath()));
        var file = FileChooser.chooseFile(descriptor, project, start);
        if (file == null) {
            return Optional.empty();
        }
        var launcher = file.toNioPath();
        if (!isLauncher(launcher)) {
            Messages.showErrorDialog(project, launcher + " is not an executable file", "Compote");
            return Optional.empty();
        }
        choose(launcher.toString());
        return Optional.of(launcher);
    }
}
