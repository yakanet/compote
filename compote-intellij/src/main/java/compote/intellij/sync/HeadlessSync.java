package compote.intellij.sync;

import com.intellij.configurationStore.StoreUtil;
import com.intellij.execution.RunManager;
import com.intellij.execution.actions.ConfigurationContext;
import com.intellij.ide.impl.ProjectUtil;
import com.intellij.ide.trustedProjects.TrustedProjects;
import com.intellij.ide.util.PropertiesComponent;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.application.ApplicationStarter;
import com.intellij.openapi.application.ReadAction;
import com.intellij.openapi.application.WriteAction;
import com.intellij.openapi.module.Module;
import com.intellij.openapi.module.ModuleManager;
import com.intellij.openapi.progress.EmptyProgressIndicator;
import com.intellij.openapi.project.DumbService;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.project.ProjectManager;
import com.intellij.openapi.projectRoots.JavaSdk;
import com.intellij.openapi.projectRoots.ProjectJdkTable;
import com.intellij.openapi.roots.CompilerModuleExtension;
import com.intellij.openapi.roots.ExportableOrderEntry;
import com.intellij.openapi.roots.ModuleRootManager;
import com.intellij.openapi.roots.ProjectFileIndex;
import com.intellij.openapi.roots.ProjectRootManager;
import com.intellij.openapi.vfs.LocalFileSystem;
import com.intellij.openapi.vfs.VfsUtilCore;
import com.intellij.psi.PsiJavaFile;
import com.intellij.psi.PsiManager;
import com.intellij.task.ProjectTaskManager;
import compote.intellij.CompoteCommand;
import compote.intellij.Launcher;
import compote.intellij.run.CompoteRunConfiguration;
import compote.intellij.run.CompoteRunConfigurationType;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.jetbrains.concurrency.Promise;

/**
 * {@code idea compote-sync <project> <compote launcher>}: syncs a project without a window, saves
 * it, and prints the modules IntelliJ ends up with, for scripts and for checking the plugin
 * against a real IDE. Compote runs on {@code JAVA_HOME}.
 */
public final class HeadlessSync implements ApplicationStarter {

    @Override
    public boolean isHeadless() {
        return true;
    }

    @Override
    public int getRequiredModality() {
        return NOT_IN_EDT;
    }

    @Override
    public void main(List<String> args) {
        try {
            if (args.size() != 3) {
                throw new IllegalArgumentException("usage: compote-sync <project directory> <compote launcher>");
            }
            var directory = Path.of(args.get(1)).toAbsolutePath().normalize();
            var command = new CompoteCommand(Path.of(args.get(2)), System.getenv("JAVA_HOME"));
            var model = CompoteModel.read(command, directory, new EmptyProgressIndicator());
            CompoteSync.refresh(model);
            // Without a window, nobody answers IntelliJ's "Trust this project?" dialog, which would wait forever.
            TrustedProjects.setProjectTrusted(directory, true);
            var project = ProjectUtil.openOrImport(directory, null, false);
            var application = ApplicationManager.getApplication();
            application.invokeAndWait(() -> {
                useJdk(project, command.javaHome());
                // The launcher of the project from now on, for IntelliJ's Build too.
                Launcher.choose(PropertiesComponent.getInstance(project), command.executable().toString());
                ProjectSync.apply(project, model);
                CompoteRunConfigurationType.addDefaults(project);
                CompoteProjectAware.track(project);
            });
            // Project.save() only schedules the save, which a process about to exit never does.
            StoreUtil.saveSettings(project, true);
            describe(project, model).forEach(System.out::println);
            DumbService.getInstance(project).waitForSmartMode();
            application.invokeAndWait(() -> runsFromContext(project, model).forEach(System.out::println));
            System.out.println(build(project));
            application.invokeAndWait(() -> ProjectManager.getInstance().closeAndDispose(project));
        } catch (Throwable e) {
            e.printStackTrace();
            System.exit(1);
        }
        System.exit(0);
    }

    /** The modules of {@code project}: folders, outputs, dependencies with their scope, and whether generated sources are sources. */
    private static List<String> describe(Project project, CompoteModel model) {
        var lines = new ArrayList<String>();
        var modules = ModuleManager.getInstance(project).getModules();
        Arrays.sort(modules, Comparator.comparing(Module::getName));
        for (var module : modules) {
            var roots = ModuleRootManager.getInstance(module);
            lines.add("module " + module.getName());
            for (var content : roots.getContentEntries()) {
                lines.add("  content " + content.getUrl());
                for (var folder : content.getSourceFolders()) {
                    lines.add("    " + folder.getRootType().getClass().getSimpleName() + testMark(folder.isTestSource())
                            + " " + folder.getUrl());
                }
                for (var folder : content.getExcludeFolderUrls()) {
                    lines.add("    excluded " + folder);
                }
            }
            var output = roots.getModuleExtension(CompilerModuleExtension.class);
            lines.add("  output " + output.getCompilerOutputUrl() + ", tests " + output.getCompilerOutputUrlForTests());
            for (var entry : roots.getOrderEntries()) {
                var scope = "";
                if (entry instanceof ExportableOrderEntry exportable) {
                    scope = " [" + exportable.getScope() + "]";
                }
                lines.add("  " + entry.getPresentableName() + scope);
            }
        }
        for (var module : model.modules()) {
            var generated = Path.of(module.generatedSources());
            if (Files.isDirectory(generated)) {
                var directory = LocalFileSystem.getInstance().refreshAndFindFileByNioFile(generated);
                var inSources = ReadAction.computeBlocking(() -> ProjectFileIndex.getInstance(project).isInSourceContent(directory));
                lines.add("generated sources of " + module.name() + " in source content: " + inSources);
            }
        }
        for (var settings : RunManager.getInstance(project).getConfigurationSettingsList(CompoteRunConfigurationType.instance())) {
            var configuration = (CompoteRunConfiguration) settings.getConfiguration();
            var options = CompoteRunConfiguration.options(configuration.module(), configuration.arguments());
            lines.add("run configuration " + settings.getName() + ": " + configuration.command() + " " + String.join(" ", options));
        }
        new CompoteProjectAware(project).getSettingsFiles().forEach(file -> lines.add("watched " + file));
        model.problems().forEach(problem -> lines.add("problem: " + problem.text()));
        return lines;
    }

    /** IntelliJ's Build Project, which Compote modules delegate to Compote (CompoteBuildRunner). */
    private static String build(Project project) throws Exception {
        var promise = new AtomicReference<Promise<ProjectTaskManager.Result>>();
        ApplicationManager.getApplication().invokeAndWait(() -> promise.set(ProjectTaskManager.getInstance(project).buildAllModules()));
        var result = promise.get().blockingGet(5, TimeUnit.MINUTES);
        return "build: errors " + result.hasErrors() + ", aborted " + result.isAborted();
    }

    /** Makes {@code javaHome}, Compote's JDK, the SDK of a project that has none, as a sandbox IDE's projects. */
    private static void useJdk(Project project, String javaHome) {
        var roots = ProjectRootManager.getInstance(project);
        if (javaHome == null || roots.getProjectSdk() != null) {
            return;
        }
        var jdk = JavaSdk.getInstance().createJdk("compote-sync JDK", javaHome, false);
        WriteAction.run(() -> {
            ProjectJdkTable.getInstance().addJdk(jdk);
            roots.setProjectSdk(jdk);
        });
    }

    /** The run configuration IntelliJ makes from each class with a main method and each test source. */
    private static List<String> runsFromContext(Project project, CompoteModel model) {
        var lines = new ArrayList<String>();
        for (var module : model.modules()) {
            for (var root : List.of(module.mainJava(), module.testJava())) {
                var directory = LocalFileSystem.getInstance().refreshAndFindFileByNioFile(Path.of(root));
                if (directory == null) {
                    continue;
                }
                VfsUtilCore.iterateChildrenRecursively(directory, null, file -> {
                    if (PsiManager.getInstance(project).findFile(file) instanceof PsiJavaFile source) {
                        for (var type : source.getClasses()) {
                            var configuration = new ConfigurationContext(type).getConfiguration();
                            if (configuration != null) {
                                lines.add("run from " + type.getQualifiedName() + ": " + configuration.getName() + " ["
                                        + configuration.getType().getId() + "]");
                            }
                        }
                    }
                    return true;
                });
            }
        }
        return lines;
    }

    private static String testMark(boolean test) {
        if (test) {
            return " (test)";
        }
        return "";
    }
}
