package compote.intellij;

import com.intellij.openapi.Disposable;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.application.ReadAction;
import com.intellij.openapi.externalSystem.autoimport.ExternalSystemProjectAware;
import com.intellij.openapi.externalSystem.autoimport.ExternalSystemProjectId;
import com.intellij.openapi.externalSystem.autoimport.ExternalSystemProjectListener;
import com.intellij.openapi.externalSystem.autoimport.ExternalSystemProjectReloadContext;
import com.intellij.openapi.externalSystem.autoimport.ExternalSystemProjectTracker;
import com.intellij.openapi.externalSystem.autoimport.ExternalSystemRefreshStatus;
import com.intellij.openapi.externalSystem.model.ProjectSystemId;
import com.intellij.openapi.module.ModuleManager;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.roots.ModuleRootManager;
import com.intellij.openapi.util.Key;
import com.intellij.psi.PsiJavaModule;
import com.intellij.util.messages.Topic;
import java.util.Set;
import java.util.TreeSet;
import org.jetbrains.jps.model.java.JavaSourceRootType;

/**
 * A synced Compote project to IntelliJ's project tracker, the one Maven's and Gradle's use: it
 * watches each module's {@code module-info.java}, shows the floating Load Changes button when one
 * changes, in the editor or on disk, and reloads as Settings | Build Tools says.
 */
record CompoteProjectAware(Project project) implements ExternalSystemProjectAware {

    private static final ProjectSystemId SYSTEM_ID = new ProjectSystemId("COMPOTE", "Compote");

    /** Where a sync tells the tracker it starts and ends. */
    private static final Topic<ExternalSystemProjectListener> SYNCS = Topic.create("Compote syncs", ExternalSystemProjectListener.class);

    /** Set on a project once registered with the tracker, which refuses a project registered twice. */
    private static final Key<Boolean> TRACKED = Key.create("compote.tracked");

    /** Registers {@code project} with the tracker, which then compares its files with the last sync; once per project. */
    static void track(Project project) {
        if (project.getUserData(TRACKED) != null) {
            return;
        }
        project.putUserData(TRACKED, true);
        var tracker = ExternalSystemProjectTracker.getInstance(project);
        var aware = new CompoteProjectAware(project);
        tracker.register(aware);
        tracker.activate(aware.getProjectId());
    }

    /** Tells the tracker of {@code project} that a sync starts. */
    static void syncStarts(Project project) {
        project.getMessageBus().syncPublisher(SYNCS).onProjectReloadStart();
    }

    /** Tells the tracker of {@code project} how a sync ended. */
    static void syncEnds(Project project, ExternalSystemRefreshStatus status) {
        project.getMessageBus().syncPublisher(SYNCS).onProjectReloadFinish(status);
    }

    @Override
    public ExternalSystemProjectId getProjectId() {
        return new ExternalSystemProjectId(SYSTEM_ID, project.getBasePath());
    }

    /** The {@code module-info.java} of each Compote module, at the root of its main sources. */
    @Override
    public Set<String> getSettingsFiles() {
        return ReadAction.computeBlocking(() -> {
            var files = new TreeSet<String>();
            var owned = ProjectSync.owned(project);
            for (var module : ModuleManager.getInstance(project).getModules()) {
                if (owned.contains(module.getName())) {
                    for (var root : ModuleRootManager.getInstance(module).getSourceRoots(JavaSourceRootType.SOURCE)) {
                        files.add(root.toNioPath().resolve(PsiJavaModule.MODULE_INFO_FILE).toString());
                    }
                }
            }
            return files;
        });
    }

    @Override
    public void subscribe(ExternalSystemProjectListener listener, Disposable parentDisposable) {
        project.getMessageBus().connect(parentDisposable).subscribe(SYNCS, listener);
    }

    @Override
    public void reloadProject(ExternalSystemProjectReloadContext context) {
        ApplicationManager.getApplication().invokeLater(() -> CompoteSync.run(project), project.getDisposed());
    }
}
