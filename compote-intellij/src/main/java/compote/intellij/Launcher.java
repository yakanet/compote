package compote.intellij;

import com.intellij.execution.configurations.PathEnvironmentVariableUtil;
import com.intellij.ide.util.PropertiesComponent;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.application.ModalityState;
import com.intellij.openapi.fileChooser.FileChooser;
import com.intellij.openapi.fileChooser.FileChooserDescriptorFactory;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.Messages;
import com.intellij.openapi.vfs.LocalFileSystem;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import java.util.function.Consumer;

/**
 * Finds the {@code compote} launcher to run: the one chosen for the project in Settings | Tools |
 * Compote, else a {@code bin/compote} in the project directory or one of its parents (a Compote
 * checkout and its examples), else the one chosen there for every project, else {@code compote} on
 * the PATH. The choices are paths of this machine: workspace and application settings, never shared.
 */
public final class Launcher {

    private static final String CHOSEN_KEY = "compote.executable";

    /** What to do when no launcher is found. */
    public static final String MISSING = "No compote launcher found: choose one in Settings | Tools | Compote";

    private Launcher() {
    }

    public static Optional<Path> find(Project project) {
        return chosen(PropertiesComponent.getInstance(project)).or(() -> above(Path.of(project.getBasePath())))
                .or(() -> chosen(PropertiesComponent.getInstance()))
                .or(() -> Optional.ofNullable(PathEnvironmentVariableUtil.findFirst("compote")).filter(Launcher::isLauncher));
    }

    /**
     * Shows in {@code show} the launcher {@code project} runs, or what to do without one; looked up
     * off the event dispatch thread, since it reads the file system and the PATH.
     */
    public static void showFound(Project project, Consumer<String> show) {
        var application = ApplicationManager.getApplication();
        application.executeOnPooledThread(() -> {
            var text = find(project).map(Path::toString).orElse(MISSING);
            application.invokeLater(() -> show.accept(text), ModalityState.any());
        });
    }

    /** The launcher chosen in {@code settings}, a project's or the application's, when it is still one. */
    private static Optional<Path> chosen(PropertiesComponent settings) {
        return Optional.ofNullable(settings.getValue(CHOSEN_KEY)).map(Path::of).filter(Launcher::isLauncher);
    }

    /**
     * Whether {@code path} can be run: an absolute path to an executable regular file. A
     * directory is "executable" for the file system, which only means it can be entered.
     */
    static boolean isLauncher(Path path) {
        return path.isAbsolute() && Files.isRegularFile(path) && Files.isExecutable(path);
    }

    /** The launcher text of the settings page for {@code settings}, a project's or the application's, empty for none. */
    static String chosenText(PropertiesComponent settings) {
        return settings.getValue(CHOSEN_KEY, "");
    }

    public static void choose(PropertiesComponent settings, String path) {
        settings.setValue(CHOSEN_KEY, path.strip(), "");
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
    public static Optional<Path> ask(Project project) {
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
        choose(PropertiesComponent.getInstance(), launcher.toString());
        return Optional.of(launcher);
    }
}
