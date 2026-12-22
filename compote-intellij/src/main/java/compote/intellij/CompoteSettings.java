package compote.intellij;

import com.intellij.ide.util.PropertiesComponent;
import com.intellij.openapi.fileChooser.FileChooserDescriptorFactory;
import com.intellij.openapi.options.Configurable;
import com.intellij.openapi.options.ShowSettingsUtil;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.TextFieldWithBrowseButton;
import com.intellij.ui.components.JBLabel;
import com.intellij.util.ui.FormBuilder;
import javax.swing.JComponent;
import javax.swing.JPanel;

/**
 * Settings | Tools | Compote: the launcher of this project and the one of every project, when the
 * one found above the project or on the PATH is not the right one, and the launcher this project
 * runs (see Launcher).
 */
public final class CompoteSettings implements Configurable {

    private final Project project;
    private TextFieldWithBrowseButton projectLauncher;
    private TextFieldWithBrowseButton defaultLauncher;
    private JBLabel inUse;

    public CompoteSettings(Project project) {
        this.project = project;
    }

    /** Opens this page; on the event dispatch thread. */
    public static void show(Project project) {
        ShowSettingsUtil.getInstance().showSettingsDialog(project, CompoteSettings.class);
    }

    @Override
    public String getDisplayName() {
        return "Compote";
    }

    @Override
    public JComponent createComponent() {
        projectLauncher = launcherField();
        defaultLauncher = launcherField();
        inUse = new JBLabel();
        return FormBuilder.createFormBuilder()
                .addLabeledComponent("Launcher of this project:", projectLauncher)
                .addTooltip("Such as bin/compote of a Compote checkout. Empty: bin/compote in the project directory"
                        + " or one of its parents, else the launcher of every project.")
                .addLabeledComponent("Launcher of every project:", defaultLauncher)
                .addTooltip("Empty: compote on the PATH.")
                .addLabeledComponent("This project runs:", inUse)
                .addComponentFillVertically(new JPanel(), 0)
                .getPanel();
    }

    private TextFieldWithBrowseButton launcherField() {
        var field = new TextFieldWithBrowseButton();
        field.addBrowseFolderListener(project, FileChooserDescriptorFactory.singleFile().withTitle("Compote Launcher"));
        return field;
    }

    @Override
    public boolean isModified() {
        return !projectLauncher.getText().strip().equals(Launcher.chosenText(projectSettings()))
                || !defaultLauncher.getText().strip().equals(Launcher.chosenText(PropertiesComponent.getInstance()));
    }

    @Override
    public void apply() {
        Launcher.choose(projectSettings(), projectLauncher.getText());
        Launcher.choose(PropertiesComponent.getInstance(), defaultLauncher.getText());
        Launcher.showFound(project, inUse::setText);
    }

    @Override
    public void reset() {
        projectLauncher.setText(Launcher.chosenText(projectSettings()));
        defaultLauncher.setText(Launcher.chosenText(PropertiesComponent.getInstance()));
        Launcher.showFound(project, inUse::setText);
    }

    private PropertiesComponent projectSettings() {
        return PropertiesComponent.getInstance(project);
    }

    @Override
    public void disposeUIResources() {
        projectLauncher = null;
        defaultLauncher = null;
        inUse = null;
    }
}
