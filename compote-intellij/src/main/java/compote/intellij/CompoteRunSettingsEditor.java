package compote.intellij;

import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.application.ModalityState;
import com.intellij.openapi.options.SettingsEditor;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.ComboBox;
import com.intellij.ui.RawCommandLineEditor;
import com.intellij.ui.components.ActionLink;
import com.intellij.ui.components.JBLabel;
import com.intellij.util.ui.FormBuilder;
import java.nio.file.Path;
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
        module = new ComboBox<>(Stream.concat(Stream.of(""), ProjectSync.owned(project).stream().sorted()).toArray(String[]::new));
        module.setEditable(true);
    }

    @Override
    protected void resetEditorFrom(CompoteRunConfiguration configuration) {
        command.setSelectedItem(configuration.command());
        module.setSelectedItem(configuration.module());
        arguments.setText(configuration.arguments());
        showLauncher();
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
            showLauncher();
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

    /** Shows the launcher a run would use, looked up off the event dispatch thread: it reads the file system and the PATH. */
    private void showLauncher() {
        var application = ApplicationManager.getApplication();
        application.executeOnPooledThread(() -> {
            var text = Launcher.find(project).map(Path::toString).orElse(Launcher.MISSING);
            application.invokeLater(() -> launcher.setText(text), ModalityState.any());
        });
    }
}
