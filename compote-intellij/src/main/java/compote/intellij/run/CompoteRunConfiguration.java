package compote.intellij.run;

import com.intellij.execution.ExecutionException;
import com.intellij.execution.Executor;
import com.intellij.execution.configurations.CommandLineState;
import com.intellij.execution.configurations.ConfigurationFactory;
import com.intellij.execution.configurations.LocatableConfigurationBase;
import com.intellij.execution.configurations.RunConfiguration;
import com.intellij.execution.configurations.RunProfileState;
import com.intellij.execution.configurations.RuntimeConfigurationError;
import com.intellij.execution.configurations.RuntimeConfigurationException;
import com.intellij.execution.process.KillableColoredProcessHandler;
import com.intellij.execution.process.ProcessHandler;
import com.intellij.execution.process.ProcessTerminatedListener;
import com.intellij.execution.runners.ExecutionEnvironment;
import com.intellij.openapi.options.SettingsEditor;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.JDOMExternalizerUtil;
import com.intellij.util.execution.ParametersListUtil;
import compote.intellij.CompoteCommand;
import compote.intellij.Launcher;
import compote.intellij.ProblemFilter;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.jdom.Element;

/**
 * A Compote command on the project, such as {@code compote test} or {@code compote run --module
 * demo.app -- arguments}, run by the launcher Launcher finds, on the project's SDK.
 */
public final class CompoteRunConfiguration extends LocatableConfigurationBase<Object> {

    /** The commands a run configuration may run, in the order the editor shows them. */
    static final List<String> COMMANDS = List.of("run", "test", "compile", "package", "dist");

    private String command = "run";
    private String module = "";
    private String arguments = "";

    CompoteRunConfiguration(Project project, ConfigurationFactory factory, String name) {
        super(project, factory, name);
    }

    public String command() {
        return command;
    }

    public String module() {
        return module;
    }

    public String arguments() {
        return arguments;
    }

    void set(String command, String module, String arguments) {
        this.command = command;
        this.module = module.strip();
        this.arguments = arguments.strip();
    }

    @Override
    public SettingsEditor<? extends RunConfiguration> getConfigurationEditor() {
        return new CompoteRunSettingsEditor(getProject());
    }

    /** Checks the fields only: the platform calls it often, some of the time on the event dispatch thread. */
    @Override
    public void checkConfiguration() throws RuntimeConfigurationException {
        if (!COMMANDS.contains(command)) {
            throw new RuntimeConfigurationError("Unknown Compote command: " + command);
        }
        if (!arguments.isEmpty() && !command.equals("run")) {
            throw new RuntimeConfigurationError("Program arguments are only for run");
        }
    }

    @Override
    public String suggestedName() {
        return name(command, module);
    }

    @Override
    public RunProfileState getState(Executor executor, ExecutionEnvironment environment) throws ExecutionException {
        var launcher = Launcher.find(getProject()).orElseThrow(() -> new ExecutionException(Launcher.MISSING));
        var directory = Path.of(getProject().getBasePath());
        var commandLine = CompoteCommand.of(getProject(), launcher).commandLine(command, directory, options(module, arguments));
        var state = new CommandLineState(environment) {
            @Override
            protected ProcessHandler startProcess() throws ExecutionException {
                var handler = new KillableColoredProcessHandler(commandLine);
                ProcessTerminatedListener.attach(handler);
                return handler;
            }
        };
        state.addConsoleFilters(new ProblemFilter(getProject(), directory));
        return state;
    }

    /** {@code Compote test}, or {@code Compote run demo.app} for a command on one module. */
    static String name(String command, String module) {
        if (module.isEmpty()) {
            return "Compote " + command;
        }
        return "Compote " + command + " " + module;
    }

    /** {@code [--module <module>] [-- <arguments>]}, after the command. */
    public static List<String> options(String module, String arguments) {
        var options = new ArrayList<String>();
        if (!module.isEmpty()) {
            options.add("--module");
            options.add(module);
        }
        if (!arguments.isEmpty()) {
            options.add("--");
            options.addAll(ParametersListUtil.parse(arguments));
        }
        return options;
    }

    @Override
    public void readExternal(Element element) {
        super.readExternal(element);
        command = JDOMExternalizerUtil.readField(element, "command", command);
        module = JDOMExternalizerUtil.readField(element, "module", module);
        arguments = JDOMExternalizerUtil.readField(element, "arguments", arguments);
    }

    @Override
    public void writeExternal(Element element) {
        super.writeExternal(element);
        JDOMExternalizerUtil.writeField(element, "command", command);
        JDOMExternalizerUtil.writeField(element, "module", module, "");
        JDOMExternalizerUtil.writeField(element, "arguments", arguments, "");
    }
}
