package compote.intellij;

import com.intellij.ide.util.PropertiesComponent;
import com.intellij.openapi.module.Module;
import com.intellij.openapi.module.ModuleManager;
import com.intellij.openapi.project.Project;
import java.util.Arrays;
import java.util.List;
import java.util.Set;

/** The modules of a project that its Compote syncs created, which the rest of the plugin acts on. */
public final class CompoteModules {

    /** The names of the modules the syncs of a project created. */
    private static final String OWNED_KEY = "compote.modules";

    private CompoteModules() {
    }

    /** The names of the modules the syncs of {@code project} created. */
    public static Set<String> owned(Project project) {
        return Set.copyOf(names(project));
    }

    /** Whether a sync of its project created {@code module}. */
    public static boolean owns(Module module) {
        return names(module.getProject()).contains(module.getName());
    }

    /** The modules of {@code project} its syncs created; in a read action. */
    public static List<Module> modules(Project project) {
        var owned = owned(project);
        return Arrays.stream(ModuleManager.getInstance(project).getModules())
                .filter(module -> owned.contains(module.getName()))
                .toList();
    }

    /** Whether a sync already ran on {@code project}. */
    public static boolean isSynced(Project project) {
        return !names(project).isEmpty();
    }

    /** Records the modules the last sync of {@code project} created. */
    public static void own(Project project, List<String> names) {
        PropertiesComponent.getInstance(project).setList(OWNED_KEY, names);
    }

    private static List<String> names(Project project) {
        var names = PropertiesComponent.getInstance(project).getList(OWNED_KEY);
        if (names == null) {
            return List.of();
        }
        return names;
    }
}
