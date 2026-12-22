package compote.intellij;

import com.intellij.ide.util.PropertiesComponent;
import com.intellij.openapi.application.WriteAction;
import com.intellij.openapi.module.Module;
import com.intellij.openapi.module.ModuleManager;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.roots.CompilerModuleExtension;
import com.intellij.openapi.roots.DependencyScope;
import com.intellij.openapi.roots.ModifiableRootModel;
import com.intellij.openapi.roots.ModuleRootManager;
import com.intellij.openapi.roots.OrderRootType;
import com.intellij.openapi.roots.impl.ModifiableModelCommitter;
import com.intellij.openapi.vfs.VfsUtil;
import com.intellij.openapi.vfs.VfsUtilCore;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.jetbrains.jps.model.java.JavaResourceRootType;
import org.jetbrains.jps.model.java.JavaSourceRootType;
import org.jetbrains.jps.model.java.JpsJavaExtensionService;

/**
 * Makes the IntelliJ modules of a project match a {@link CompoteModel}: one Java module per
 * Compote module, named after it. The modules a sync creates are Compote's: a later sync rewrites
 * those whose model changed, in one commit, and removes those the model no longer has. A module
 * of someone else (Maven's, the one IntelliJ creates when it opens a directory) is left alone,
 * unless it has the same directory as a Compote module, which IntelliJ does not allow.
 */
final class ProjectSync {

    /** The module type of a Java module, stable across IntelliJ versions. */
    private static final String JAVA_MODULE = "JAVA_MODULE";

    /** The names of the modules the syncs of a project created. */
    private static final String OWNED_KEY = "compote.modules";

    /** Per module, the hash of the model it was last configured from. */
    private static final String HASH_KEY = "compote.module.";

    /**
     * The version of the way {@link #configure} maps a module, part of each module's hash: a
     * plugin that maps differently rewrites modules whose model did not change. Raise it with
     * any change to configure.
     */
    private static final int MAPPING = 2;

    private ProjectSync() {
    }

    /** Whether a sync already ran on {@code project}. */
    static boolean isSynced(Project project) {
        return !owned(project).isEmpty();
    }

    /** Applies {@code model} to {@code project}; on the event dispatch thread. */
    static void apply(Project project, CompoteModel model) {
        var properties = PropertiesComponent.getInstance(project);
        var created = new HashSet<String>();
        var modules = WriteAction.compute(() -> updateModules(project, model, created));
        var changed = new ArrayList<ModifiableRootModel>();
        var hashes = new HashMap<String, String>();
        for (var module : model.modules()) {
            var hash = MAPPING + ":" + module.hashCode();
            if (created.contains(module.name()) || !hash.equals(properties.getValue(HASH_KEY + module.name()))) {
                var root = ModuleRootManager.getInstance(modules.get(module.name())).getModifiableModel();
                configure(root, module, modules);
                changed.add(root);
                hashes.put(module.name(), hash);
            }
        }
        if (!changed.isEmpty()) {
            WriteAction.run(() -> ModifiableModelCommitter.multiCommit(changed,
                    ModuleManager.getInstance(project).getModifiableModel()));
        }
        hashes.forEach((name, hash) -> properties.setValue(HASH_KEY + name, hash));
        properties.setList(OWNED_KEY, model.modules().stream().map(CompoteModel.Module::name).toList());
    }

    /** The names of the modules the syncs of {@code project} created. */
    static Set<String> owned(Project project) {
        var names = PropertiesComponent.getInstance(project).getList(OWNED_KEY);
        if (names == null) {
            return Set.of();
        }
        return Set.copyOf(names);
    }

    /**
     * Creates the modules the model has and the project does not; removes the Compote modules the
     * model no longer has, and the other modules in a Compote module's directory.
     */
    private static Map<String, Module> updateModules(Project project, CompoteModel model, Set<String> created) {
        var manager = ModuleManager.getInstance(project).getModifiableModel();
        var owned = owned(project);
        var names = model.modules().stream().map(CompoteModel.Module::name).collect(Collectors.toSet());
        var roots = model.modules().stream().map(module -> Path.of(module.root())).collect(Collectors.toSet());
        for (var existing : manager.getModules()) {
            var name = existing.getName();
            if (!names.contains(name) && (owned.contains(name) || hasRootIn(existing, roots))) {
                manager.disposeModule(existing);
            }
        }
        var modules = new HashMap<String, Module>();
        for (var module : model.modules()) {
            var found = manager.findModuleByName(module.name());
            if (found == null) {
                found = manager.newModule(moduleFile(project, module), JAVA_MODULE);
                created.add(module.name());
            }
            modules.put(module.name(), found);
        }
        manager.commit();
        return modules;
    }

    private static boolean hasRootIn(Module module, Set<Path> roots) {
        return Arrays.stream(ModuleRootManager.getInstance(module).getContentRootUrls())
                .anyMatch(url -> roots.contains(Path.of(VfsUtilCore.urlToPath(url))));
    }

    /** {@code .idea/modules/<name>.iml}, where IntelliJ keeps the modules it imports. */
    private static Path moduleFile(Project project, CompoteModel.Module module) {
        return Path.of(project.getBasePath(), ".idea", "modules", module.name() + ".iml");
    }

    private static void configure(ModifiableRootModel root, CompoteModel.Module module, Map<String, Module> modules) {
        root.clear();
        root.inheritSdk();
        var content = root.addContentEntry(url(module.root()));
        content.addSourceFolder(url(module.mainJava()), false);
        content.addSourceFolder(url(module.mainResources()), JavaResourceRootType.RESOURCE);
        content.addSourceFolder(url(module.testJava()), true);
        content.addSourceFolder(url(module.testResources()), JavaResourceRootType.TEST_RESOURCE);
        // Below the excluded build directory, as Maven's generated sources are.
        content.addSourceFolder(url(module.generatedSources()), JavaSourceRootType.SOURCE,
                JpsJavaExtensionService.getInstance().createSourceRootProperties("", true));
        content.addExcludeFolder(url(module.buildDir()));

        var output = root.getModuleExtension(CompilerModuleExtension.class);
        output.inheritCompilerOutputPath(false);
        // Compote's own: IntelliJ's Build runs Compote (CompoteBuildRunner), so that its run configurations run what Compote built.
        output.setCompilerOutputPath(url(module.classes()));
        output.setCompilerOutputPathForTests(url(module.testClasses()));

        dependOn(root, module.projectModules(), modules, DependencyScope.COMPILE);
        dependOn(root, module.testProjectModules(), modules, DependencyScope.TEST);
        for (var library : module.libraries()) {
            addLibrary(root, library.module() + " (" + library.origin() + ")", library.path(), Scopes.of(library));
        }
    }

    private static void dependOn(ModifiableRootModel root, List<String> names, Map<String, Module> modules,
                                 DependencyScope scope) {
        for (var name : names) {
            root.addModuleOrderEntry(modules.get(name)).setScope(scope);
        }
    }

    private static void addLibrary(ModifiableRootModel root, String name, String path, DependencyScope scope) {
        var library = root.getModuleLibraryTable().createLibrary(name);
        var model = library.getModifiableModel();
        model.addRoot(VfsUtil.getUrlForLibraryRoot(Path.of(path)), OrderRootType.CLASSES);
        model.commit();
        root.findLibraryOrderEntry(library).setScope(scope);
    }

    private static String url(String path) {
        return VfsUtilCore.pathToUrl(path);
    }
}
