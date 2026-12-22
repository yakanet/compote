package compote.intellij;

import com.intellij.build.BuildViewManager;
import com.intellij.build.DefaultBuildDescriptor;
import com.intellij.build.FilePosition;
import com.intellij.build.events.MessageEvent;
import com.intellij.build.progress.BuildProgress;
import com.intellij.build.progress.BuildProgressDescriptor;
import com.intellij.execution.ExecutionException;
import com.intellij.execution.JavaTestConfigurationBase;
import com.intellij.execution.process.OSProcessHandler;
import com.intellij.execution.process.ProcessEvent;
import com.intellij.execution.process.ProcessListener;
import com.intellij.execution.process.ProcessOutputType;
import com.intellij.openapi.application.ReadAction;
import com.intellij.openapi.module.ModuleManager;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.roots.ModuleRootManager;
import com.intellij.openapi.util.Key;
import com.intellij.openapi.vfs.LocalFileSystem;
import com.intellij.openapi.vfs.VfsUtilCore;
import com.intellij.task.ModuleBuildTask;
import com.intellij.task.ProjectTask;
import com.intellij.task.ProjectTaskContext;
import com.intellij.task.ProjectTaskRunner;
import com.intellij.task.TaskRunnerResults;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import org.jetbrains.concurrency.Promise;
import org.jetbrains.concurrency.Promises;

/**
 * IntelliJ's Build of Compote modules, delegated to {@code compote compile} for the whole project
 * ({@code --tests} for a Build of IntelliJ's own or before a test run, which needs the tests
 * compiled, not run), in the Build tool window with each problem linked to its file and line.
 * IntelliJ never compiles a Compote module itself: what runs, from its own run configurations
 * too, is what Compote built, extensions included.
 */
public final class CompoteBuildRunner extends ProjectTaskRunner {

    @Override
    public boolean canRun(Project project, ProjectTask task, ProjectTaskContext context) {
        return task instanceof ModuleBuildTask build && ProjectSync.owned(project).contains(build.getModule().getName());
    }

    @Override
    public Promise<Result> run(Project project, ProjectTaskContext context, ProjectTask... tasks) {
        var options = options(context, tasks);
        var directory = Path.of(project.getBasePath());
        var progress = BuildViewManager.createBuildProgress(project);
        var title = String.join(" ", "compote compile", String.join(" ", options)).strip() + " (whole project)";
        progress.start(new Descriptor(title, new DefaultBuildDescriptor(new Object(), title, directory.toString(),
                System.currentTimeMillis())));
        return Promises.runAsync(() -> build(project, directory, options, progress));
    }

    /**
     * {@code --tests} when IntelliJ wants the tests and something may run them: a Build of its own,
     * or a test run configuration. An application's run needs no tests, though IntelliJ asks for them.
     */
    private static List<String> options(ProjectTaskContext context, ProjectTask... tasks) {
        var configuration = context.getRunConfiguration();
        var testsWanted = Arrays.stream(tasks).anyMatch(task -> task instanceof ModuleBuildTask build && build.isIncludeTests());
        if (testsWanted && (configuration == null || configuration instanceof JavaTestConfigurationBase)) {
            return List.of("--tests");
        }
        return List.of();
    }

    private record Descriptor(String getTitle, DefaultBuildDescriptor getBuildDescriptor) implements BuildProgressDescriptor {
    }

    /** Runs Compote, shows its output and problems in {@code progress}, and says how it ended. */
    private static Result build(Project project, Path directory, List<String> options, BuildProgress<BuildProgressDescriptor> progress) {
        var launcher = Launcher.find(project);
        if (launcher.isEmpty()) {
            progress.message(Launcher.MISSING, Launcher.MISSING, MessageEvent.Kind.ERROR, null).fail();
            return TaskRunnerResults.FAILURE;
        }
        try {
            var handler = new OSProcessHandler(CompoteCommand.of(project, launcher.get()).commandLine("compile", directory, options));
            handler.addProcessListener(new OutputLines(directory, progress, new StringBuilder()));
            handler.startNotify();
            handler.waitFor();
            LocalFileSystem.getInstance().refreshNioFiles(buildDirectories(project), true, true, null);
            if (handler.getExitCode() == 0) {
                progress.finish();
                return TaskRunnerResults.SUCCESS;
            }
            progress.fail();
            return TaskRunnerResults.FAILURE;
        } catch (ExecutionException e) {
            progress.message("cannot run " + launcher.get(), e.getMessage(), MessageEvent.Kind.ERROR, null).fail();
            return TaskRunnerResults.FAILURE;
        }
    }

    /** Where Compote wrote, behind IntelliJ's back: the build directory of each Compote module, which a sync excludes. */
    private static List<Path> buildDirectories(Project project) {
        return ReadAction.computeBlocking(() -> {
            var owned = ProjectSync.owned(project);
            return Arrays.stream(ModuleManager.getInstance(project).getModules())
                    .filter(module -> owned.contains(module.getName()))
                    .flatMap(module -> Arrays.stream(ModuleRootManager.getInstance(module).getExcludeRootUrls()))
                    .map(url -> Path.of(VfsUtilCore.urlToPath(url)))
                    .toList();
        });
    }

    /**
     * Compote's output line by line: all of it in the console, each problem also as a message at
     * its file and line.
     *
     * @param pending the start of a line not ended yet
     */
    private record OutputLines(Path directory, BuildProgress<BuildProgressDescriptor> progress, StringBuilder pending)
            implements ProcessListener {

        /** ProcessListener declares a raw Key. */
        @Override
        @SuppressWarnings("rawtypes")
        public void onTextAvailable(ProcessEvent event, Key outputType) {
            if (outputType instanceof ProcessOutputType type && !ProcessOutputType.isSystem(type)) {
                progress.output(event.getText(), type);
                if (ProcessOutputType.isStderr(type)) {
                    pending.append(event.getText());
                    for (var end = pending.indexOf("\n"); end >= 0; end = pending.indexOf("\n")) {
                        problem(pending.substring(0, end));
                        pending.delete(0, end + 1);
                    }
                }
            }
        }

        private void problem(String line) {
            ProblemFilter.link(line).ifPresent(link -> progress.fileMessage(link.message(), line, kind(link.severity()),
                    new FilePosition(directory.resolve(link.file()), link.line() - 1, 0)));
        }

        private static MessageEvent.Kind kind(String severity) {
            return switch (severity) {
                case "error" -> MessageEvent.Kind.ERROR;
                case "warning" -> MessageEvent.Kind.WARNING;
                default -> MessageEvent.Kind.INFO;
            };
        }
    }
}
