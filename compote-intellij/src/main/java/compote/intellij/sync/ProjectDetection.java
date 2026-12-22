package compote.intellij.sync;

import com.intellij.notification.NotificationAction;
import com.intellij.notification.NotificationType;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.startup.ProjectActivity;
import compote.intellij.CompoteModules;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.stream.Stream;
import kotlin.Unit;
import kotlin.coroutines.Continuation;

/**
 * Once a project is open, has IntelliJ's project tracker watch a synced Compote project (see
 * CompoteProjectAware), or suggests a sync when it looks like a Compote project never synced: a
 * {@code module-info.java} in Maven's layout, here or one directory below, and no Maven or
 * Gradle build file, whose own importers then own the project. Weaker than Compote's own search
 * on purpose: a suggestion, never an action.
 */
public final class ProjectDetection implements ProjectActivity {

    private static final String MODULE_INFO = "src/main/java/module-info.java";

    @Override
    public Object execute(Project project, Continuation<? super Unit> continuation) {
        var base = project.getBasePath();
        if (CompoteModules.isSynced(project)) {
            CompoteProjectAware.track(project);
        } else if (base != null && looksLikeCompote(Path.of(base))) {
            CompoteSync.notification("Compote project", "Sync it to get its modules and libraries.",
                            NotificationType.INFORMATION)
                    .addAction(NotificationAction.createSimpleExpiring("Sync", () -> CompoteSync.run(project)))
                    .notify(project);
        }
        return Unit.INSTANCE;
    }

    private static boolean looksLikeCompote(Path base) {
        if (Stream.of("pom.xml", "build.gradle", "build.gradle.kts").anyMatch(file -> Files.exists(base.resolve(file)))) {
            return false;
        }
        if (Files.isRegularFile(base.resolve(MODULE_INFO))) {
            return true;
        }
        try (var children = Files.list(base)) {
            return children.anyMatch(child -> Files.isRegularFile(child.resolve(MODULE_INFO)));
        } catch (IOException e) {
            return false;
        }
    }
}
