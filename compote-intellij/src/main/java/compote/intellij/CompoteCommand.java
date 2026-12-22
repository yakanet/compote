package compote.intellij;

import com.intellij.execution.configurations.GeneralCommandLine;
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
public record CompoteCommand(Path executable, String javaHome) {

    /** {@code launcher} on the project's SDK: the user's shell may point to another JDK. */
    public static CompoteCommand of(Project project, Path launcher) {
        var sdk = ProjectRootManager.getInstance(project).getProjectSdk();
        if (sdk == null) {
            return new CompoteCommand(launcher, null);
        }
        return new CompoteCommand(launcher, sdk.getHomePath());
    }

    /** {@code compote <command> -C <directory> <options>}, run in {@code directory}. */
    public GeneralCommandLine commandLine(String command, Path directory, List<String> options) {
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
}
