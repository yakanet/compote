package compote.intellij;

import com.intellij.execution.ExecutionException;
import com.intellij.execution.configurations.GeneralCommandLine;
import com.intellij.execution.process.CapturingProcessHandler;
import com.intellij.openapi.progress.ProcessCanceledException;
import com.intellij.openapi.progress.ProgressIndicator;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;

/**
 * Runs the {@code compote} launcher.
 *
 * @param executable the launcher, such as {@code bin/compote} of a Compote checkout
 * @param javaHome   the JDK Compote runs on, the project's SDK, or null to keep the environment's
 */
record CompoteCommand(Path executable, String javaHome) {

    /**
     * Runs {@code compote model} on {@code projectDirectory}; cancelling {@code indicator} stops it.
     *
     * @throws CompoteException when Compote cannot start, fails, or prints something else than a model
     */
    CompoteModel model(Path projectDirectory, ProgressIndicator indicator) {
        var command = new GeneralCommandLine(executable.toString(), "model", "-C", projectDirectory.toString())
                .withWorkingDirectory(projectDirectory)
                .withCharset(StandardCharsets.UTF_8);
        if (javaHome != null) {
            command.withEnvironment("JAVA_HOME", javaHome);
        }
        try {
            var output = new CapturingProcessHandler(command).runProcessWithProgressIndicator(indicator);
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
