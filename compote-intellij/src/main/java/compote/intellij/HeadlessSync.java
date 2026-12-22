package compote.intellij;

import com.intellij.execution.RunManager;
import com.intellij.ide.impl.ProjectUtil;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.application.ApplicationStarter;
import com.intellij.openapi.application.ReadAction;
import com.intellij.openapi.module.Module;
import com.intellij.openapi.module.ModuleManager;
import com.intellij.openapi.progress.EmptyProgressIndicator;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.project.ProjectManager;
import com.intellij.openapi.roots.CompilerModuleExtension;
import com.intellij.openapi.roots.ExportableOrderEntry;
import com.intellij.openapi.roots.ModuleRootManager;
import com.intellij.openapi.roots.ProjectFileIndex;
import com.intellij.openapi.vfs.LocalFileSystem;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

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
            var model = command.model(directory, new EmptyProgressIndicator());
            CompoteSync.refresh(model);
            var project = ProjectUtil.openOrImport(directory, null, false);
            var application = ApplicationManager.getApplication();
            application.invokeAndWait(() -> {
                ProjectSync.apply(project, model);
                CompoteRunConfigurationType.addDefaults(project);
                project.save();
            });
            describe(project, model).forEach(System.out::println);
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
        model.problems().forEach(problem -> lines.add("problem: " + problem.text()));
        return lines;
    }

    private static String testMark(boolean test) {
        if (test) {
            return " (test)";
        }
        return "";
    }
}
