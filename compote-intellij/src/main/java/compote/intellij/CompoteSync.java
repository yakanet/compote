package compote.intellij;

import com.intellij.notification.Notification;
import com.intellij.notification.NotificationGroupManager;
import com.intellij.notification.NotificationType;
import com.intellij.openapi.progress.ProgressIndicator;
import com.intellij.openapi.progress.ProgressManager;
import com.intellij.openapi.progress.Task;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.roots.ProjectRootManager;
import com.intellij.openapi.vfs.LocalFileSystem;
import java.nio.file.Path;
import java.util.stream.Collectors;

/**
 * A sync of one project: runs {@code compote model} in the background, then applies the model on
 * the event dispatch thread and says what happened.
 */
final class CompoteSync {

    /** The notification group of plugin.xml. */
    private static final String NOTIFICATIONS = "Compote";

    private static final int PROBLEMS_SHOWN = 5;

    private CompoteSync() {
    }

    /** Syncs {@code project}, asking for the launcher when none is found; on the event dispatch thread. */
    static void run(Project project) {
        var launcher = Launcher.find(project).or(() -> Launcher.ask(project));
        if (launcher.isEmpty()) {
            return;
        }
        var command = new CompoteCommand(launcher.get(), projectJdk(project));
        var directory = Path.of(project.getBasePath());
        ProgressManager.getInstance().run(new Task.Backgroundable(project, "Syncing Compote project", true) {
            private CompoteModel model;

            @Override
            public void run(ProgressIndicator indicator) {
                model = command.model(directory, indicator);
                refresh(model);
            }

            @Override
            public void onSuccess() {
                ProjectSync.apply(project, model);
                report(project, model, command.executable(), command.javaHome());
            }

            @Override
            public void onThrowable(Throwable error) {
                notification("Compote sync failed", message(error), NotificationType.ERROR).notify(project);
            }
        });
    }

    /**
     * Makes IntelliJ look at the jars and generated sources of {@code model} before they become
     * roots, so that the sync commits valid roots once; off the event dispatch thread.
     */
    static void refresh(CompoteModel model) {
        var files = LocalFileSystem.getInstance();
        files.refreshNioFiles(model.modules().stream().flatMap(module -> module.libraries().stream())
                .map(library -> Path.of(library.path())).distinct().toList(), false, false, null);
        files.refreshNioFiles(model.modules().stream().map(module -> Path.of(module.generatedSources())).toList(),
                false, true, null);
    }

    /** The home of the project's SDK, which Compote runs on: the user's shell may point to another JDK. */
    private static String projectJdk(Project project) {
        var sdk = ProjectRootManager.getInstance(project).getProjectSdk();
        if (sdk == null) {
            return null;
        }
        return sdk.getHomePath();
    }

    private static void report(Project project, CompoteModel model, Path launcher, String javaHome) {
        if (javaHome == null) {
            notification("Compote: no project SDK",
                    "Choose a JDK 25 in File | Project Structure | Project: the modules use the project's SDK.",
                    NotificationType.WARNING).notify(project);
        }
        var synced = "Synced " + model.modules().size() + " module(s) with " + launcher + ": "
                + model.modules().stream().map(CompoteModel.Module::name).collect(Collectors.joining(", "));
        if (model.problems().isEmpty()) {
            notification("Compote", synced, NotificationType.INFORMATION).notify(project);
            return;
        }
        var problems = model.problems().stream().limit(PROBLEMS_SHOWN).map(CompoteModel.Problem::text)
                .collect(Collectors.joining("<br>"));
        var type = NotificationType.WARNING;
        if (model.problems().stream().anyMatch(CompoteModel.Problem::isError)) {
            type = NotificationType.ERROR;
        }
        notification("Compote: " + model.problems().size() + " problem(s)", synced + "<br>" + problems, type)
                .notify(project);
    }

    private static String message(Throwable error) {
        if (error instanceof CompoteException) {
            return error.getMessage().replace("\n", "<br>");
        }
        return error.toString();
    }

    static Notification notification(String title, String content, NotificationType type) {
        return NotificationGroupManager.getInstance().getNotificationGroup(NOTIFICATIONS)
                .createNotification(title, content, type);
    }
}
