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

    private Launcher() {
    }

    static Optional<Path> find(Project project) {
        return chosen().or(() -> above(Path.of(project.getBasePath())))
                .or(() -> Optional.ofNullable(PathEnvironmentVariableUtil.findFirst("compote")));
    }

    /** The launcher chosen in the settings, when it is still an executable file. */
    static Optional<Path> chosen() {
        return Optional.ofNullable(PropertiesComponent.getInstance().getValue(CHOSEN_KEY)).map(Path::of)
                .filter(Files::isExecutable);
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
            if (Files.isExecutable(launcher)) {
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
        if (!Files.isExecutable(launcher)) {
            Messages.showErrorDialog(project, launcher + " is not executable", "Compote");
            return Optional.empty();
        }
        choose(launcher.toString());
        return Optional.of(launcher);
    }
}
