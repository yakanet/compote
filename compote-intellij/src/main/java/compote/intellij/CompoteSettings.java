package compote.intellij;

import com.intellij.openapi.fileChooser.FileChooserDescriptorFactory;
import com.intellij.openapi.options.Configurable;
import com.intellij.openapi.options.ShowSettingsUtil;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.TextFieldWithBrowseButton;
import java.awt.BorderLayout;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;

/** Settings | Tools | Compote: the launcher, when the one found above the project or on the PATH is not the right one. */
public final class CompoteSettings implements Configurable {

    private TextFieldWithBrowseButton launcher;

    /** Opens this page; on the event dispatch thread. */
    static void show(Project project) {
        ShowSettingsUtil.getInstance().showSettingsDialog(project, CompoteSettings.class);
    }

    @Override
    public String getDisplayName() {
        return "Compote";
    }

    @Override
    public JComponent createComponent() {
        launcher = new TextFieldWithBrowseButton();
        launcher.addBrowseFolderListener(null, FileChooserDescriptorFactory.singleFile().withTitle("Compote Launcher"));
        var panel = new JPanel(new BorderLayout(0, 8));
        var fields = new JPanel(new BorderLayout(8, 0));
        fields.add(new JLabel("Launcher:"), BorderLayout.WEST);
        fields.add(launcher, BorderLayout.CENTER);
        panel.add(fields, BorderLayout.NORTH);
        panel.add(new JLabel("<html>An absolute path to an executable file. Empty, or not such a file: bin/compote"
                + " in the project directory or one of its parents, else compote on the PATH.</html>"), BorderLayout.CENTER);
        return panel;
    }

    @Override
    public boolean isModified() {
        return !launcher.getText().strip().equals(Launcher.chosenText());
    }

    @Override
    public void apply() {
        Launcher.choose(launcher.getText());
    }

    @Override
    public void reset() {
        launcher.setText(Launcher.chosenText());
    }

    @Override
    public void disposeUIResources() {
        launcher = null;
    }
}
