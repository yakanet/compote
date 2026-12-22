package compote.intellij.run;

import com.intellij.execution.RunManager;
import com.intellij.execution.configurations.ConfigurationTypeUtil;
import com.intellij.execution.configurations.RunConfiguration;
import com.intellij.execution.configurations.SimpleConfigurationType;
import com.intellij.ide.util.PropertiesComponent;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.NotNullLazyValue;
import compote.intellij.CompoteIcons;

/** The Compote run configurations: a Compote command on the project, in a console. */
public final class CompoteRunConfigurationType extends SimpleConfigurationType {

    /** Set once a project got the usual run configurations, so that deleting them is for good. */
    private static final String DEFAULTS_KEY = "compote.runConfigurations";

    public CompoteRunConfigurationType() {
        super("Compote", "Compote", "Runs a Compote command: compile, test, run, package or dist",
                NotNullLazyValue.lazy(() -> CompoteIcons.COMPOTE));
    }

    public static CompoteRunConfigurationType instance() {
        return ConfigurationTypeUtil.findConfigurationType(CompoteRunConfigurationType.class);
    }

    @Override
    public RunConfiguration createTemplateConfiguration(Project project) {
        return new CompoteRunConfiguration(project, this, "Compote");
    }

    /**
     * Gives {@code project} {@code Compote test} and {@code Compote run}, the latter selected, the
     * first time it is synced unless it already has Compote run configurations; on the event
     * dispatch thread.
     */
    public static void addDefaults(Project project) {
        var properties = PropertiesComponent.getInstance(project);
        var runManager = RunManager.getInstance(project);
        var type = instance();
        if (properties.getBoolean(DEFAULTS_KEY) || !runManager.getConfigurationSettingsList(type).isEmpty()) {
            return;
        }
        for (var command : new String[] {"test", "run"}) {
            var settings = runManager.createConfiguration(CompoteRunConfiguration.name(command, ""), type);
            ((CompoteRunConfiguration) settings.getConfiguration()).set(command, "", "");
            runManager.addConfiguration(settings);
            runManager.setSelectedConfiguration(settings);
        }
        properties.setValue(DEFAULTS_KEY, true);
    }
}
