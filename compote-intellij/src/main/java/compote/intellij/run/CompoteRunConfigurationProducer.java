package compote.intellij.run;

import com.intellij.execution.actions.ConfigurationContext;
import com.intellij.execution.actions.ConfigurationFromContext;
import com.intellij.execution.actions.LazyRunConfigurationProducer;
import com.intellij.execution.configurations.ConfigurationFactory;
import com.intellij.openapi.roots.ProjectFileIndex;
import com.intellij.openapi.util.Ref;
import com.intellij.psi.PsiClass;
import com.intellij.psi.PsiElement;
import com.intellij.psi.util.PsiMethodUtil;
import com.intellij.psi.util.PsiTreeUtil;
import com.intellij.psi.util.PsiUtilCore;
import compote.intellij.CompoteModules;
import java.util.Optional;

/**
 * Makes the Run of a context in a Compote module a Compote run configuration: {@code compote test}
 * from a test source, {@code compote run --module <module>} from a class with a main method, which
 * runs the module's main class whichever class it is. It comes before IntelliJ's own (Application,
 * JUnit), which run the classes IntelliJ compiled, built from the stubs of generated classes and
 * without what extensions do to the bytecode; those stay offered, for their debugger.
 */
public final class CompoteRunConfigurationProducer extends LazyRunConfigurationProducer<CompoteRunConfiguration> {

    /** A command, and the module it runs, empty for the whole project. */
    private record Target(String command, String module) {
    }

    @Override
    public ConfigurationFactory getConfigurationFactory() {
        return CompoteRunConfigurationType.instance();
    }

    @Override
    protected boolean setupConfigurationFromContext(CompoteRunConfiguration configuration, ConfigurationContext context,
                                                    Ref<PsiElement> sourceElement) {
        var target = target(context);
        if (target.isEmpty()) {
            return false;
        }
        configuration.set(target.get().command(), target.get().module(), "");
        configuration.setGeneratedName();
        return true;
    }

    @Override
    public boolean isConfigurationFromContext(CompoteRunConfiguration configuration, ConfigurationContext context) {
        return configuration.arguments().isEmpty() && target(context).map(target -> target.command().equals(configuration.command())
                && target.module().equals(configuration.module())).orElse(false);
    }

    /** Called only where this producer made a configuration: in a Compote module, any other one runs IntelliJ's classes. */
    @Override
    public boolean isPreferredConfiguration(ConfigurationFromContext self, ConfigurationFromContext other) {
        return !(other.getConfiguration() instanceof CompoteRunConfiguration);
    }

    private static Optional<Target> target(ConfigurationContext context) {
        var module = context.getModule();
        var location = context.getPsiLocation();
        if (module == null || location == null || !CompoteModules.owns(module)) {
            return Optional.empty();
        }
        var file = PsiUtilCore.getVirtualFile(location);
        if (file != null && ProjectFileIndex.getInstance(module.getProject()).isInTestSourceContent(file)) {
            return Optional.of(new Target("test", ""));
        }
        var type = PsiTreeUtil.getParentOfType(location, PsiClass.class, false);
        if (type != null && PsiMethodUtil.hasMainMethod(type)) {
            return Optional.of(new Target("run", module.getName()));
        }
        return Optional.empty();
    }
}
