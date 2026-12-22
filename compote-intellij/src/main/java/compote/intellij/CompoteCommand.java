package compote.intellij;

import com.intellij.execution.ExecutionException;
import com.intellij.execution.configurations.GeneralCommandLine;
import com.intellij.execution.process.CapturingProcessHandler;
import com.intellij.openapi.progress.ProcessCanceledException;
import com.intellij.openapi.progress.ProgressIndicator;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.roots.ProjectRootManager;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Runs the {@code compote} launcher.
 *
 * @param executable the launcher, such as {@code bin/compote} of a Compote checkout
 * @param javaHome   the JDK Compote runs on, the project's SDK, or null to keep the environment's
 */
record CompoteCommand(Path executable, String javaHome) {

    /** {@code launcher} on the project's SDK: the user's shell may point to another JDK. */
    static CompoteCommand of(Project project, Path launcher) {
        var sdk = ProjectRootManager.getInstance(project).getProjectSdk();
        if (sdk == null) {
            return new CompoteCommand(launcher, null);
        }
        return new CompoteCommand(launcher, sdk.getHomePath());
    }

    /** {@code compote <command> -C <directory> <options>}, run in {@code directory}. */
    GeneralCommandLine commandLine(String command, Path directory, List<String> options) {
        var arguments = new ArrayList<>(List.of(executable.toString(), command, "-C", directory.toString()));
        arguments.addAll(options);
        var commandLine = new GeneralCommandLine(arguments)
                .withWorkingDirectory(directory)
                .withCharset(StandardCharsets.UTF_8);
        if (javaHome != null) {
            commandLine.withEnvironment("JAVA_HOME", javaHome);
        }
        return commandLine;
    }

    /**
     * Runs {@code compote model} on {@code projectDirectory}; cancelling {@code indicator} stops it.
     *
     * @throws CompoteException when Compote cannot start, fails, or prints something else than a model
     */
    CompoteModel model(Path projectDirectory, ProgressIndicator indicator) {
        try {
            var output = new CapturingProcessHandler(commandLine("model", projectDirectory, List.of()))
                    .runProcessWithProgressIndicator(indicator);
            if (output.isCancelled()) {
                throw new ProcessCanceledException();
            }
            if (output.getExitCode() != 0) {
                throw new CompoteException("compote model failed (exit code " + output.getExitCode() + "):\n"
                        + output.getStderr().strip());
            }
            return CompoteModel.parse(output.getStdout());
        } catch (ExecutionException e) {
            throw new CompoteException("cannot run " + executable + ": " + e.getMessage());
        }
    }
}
