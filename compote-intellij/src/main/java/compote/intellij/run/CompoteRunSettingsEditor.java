package compote.intellij.run;

import com.intellij.openapi.options.SettingsEditor;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.ComboBox;
import com.intellij.ui.RawCommandLineEditor;
import com.intellij.ui.components.ActionLink;
import com.intellij.ui.components.JBLabel;
import com.intellij.util.ui.FormBuilder;
import compote.intellij.CompoteModules;
import compote.intellij.CompoteSettings;
import compote.intellij.Launcher;
import java.util.Objects;
import java.util.stream.Stream;
import javax.swing.JComponent;

/** The editor of a Compote run configuration: command, module, program arguments, and the launcher used. */
final class CompoteRunSettingsEditor extends SettingsEditor<CompoteRunConfiguration> {

    private final Project project;
    private final ComboBox<String> command = new ComboBox<>(CompoteRunConfiguration.COMMANDS.toArray(String[]::new));
    private final ComboBox<String> module;
    private final RawCommandLineEditor arguments = new RawCommandLineEditor();
    private final JBLabel launcher = new JBLabel();

    CompoteRunSettingsEditor(Project project) {
        this.project = project;
        module = new ComboBox<>(Stream.concat(Stream.of(""), CompoteModules.owned(project).stream().sorted()).toArray(String[]::new));
        module.setEditable(true);
    }

    @Override
    protected void resetEditorFrom(CompoteRunConfiguration configuration) {
        command.setSelectedItem(configuration.command());
        module.setSelectedItem(configuration.module());
        arguments.setText(configuration.arguments());
        Launcher.showFound(project, launcher::setText);
    }

    @Override
    protected void applyEditorTo(CompoteRunConfiguration configuration) {
        configuration.set((String) command.getSelectedItem(), Objects.toString(module.getEditor().getItem(), ""),
                arguments.getText());
    }

    @Override
    protected JComponent createEditor() {
        var change = new ActionLink("Change...", event -> {
            CompoteSettings.show(project);
            Launcher.showFound(project, launcher::setText);
        });
        return FormBuilder.createFormBuilder()
                .addLabeledComponent("Command:", command)
                .addLabeledComponent("Module:", module)
                .addTooltip("The module to run or distribute; empty for the only one with a main class")
                .addLabeledComponent("Program arguments:", arguments)
                .addLabeledComponent("Launcher:", launcher)
                .addComponentToRightColumn(change)
                .getPanel();
    }
}
