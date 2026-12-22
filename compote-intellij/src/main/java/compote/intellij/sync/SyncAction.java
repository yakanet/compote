package compote.intellij.sync;

import com.intellij.openapi.actionSystem.ActionUpdateThread;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.project.DumbAwareAction;

/** Tools | Sync Compote Project. */
public final class SyncAction extends DumbAwareAction {

    @Override
    public void actionPerformed(AnActionEvent event) {
        var project = event.getProject();
        if (project != null) {
            CompoteSync.run(project);
        }
    }

    @Override
    public void update(AnActionEvent event) {
        event.getPresentation().setEnabled(event.getProject() != null);
    }

    @Override
    public ActionUpdateThread getActionUpdateThread() {
        return ActionUpdateThread.BGT;
    }
}
