package compote.core.compile;

import compote.core.Problem;
import compote.core.config.ModuleConfig;
import compote.core.internal.Problems;
import java.lang.module.ModuleFinder;
import java.util.HashSet;
import java.util.TreeSet;

/**
 * Checks that the {@code requires} of a module and its {@code @Dependency} declarations agree,
 * before javac reports the same mistakes less clearly.
 */
public final class ModulePathCheck {

    private ModulePathCheck() {
    }

    public static void check(ModuleConfig config, ModulePath modulePath, Problems problems) {
        var required = new HashSet<String>();
        var system = ModuleFinder.ofSystem();
        for (var requirement : config.requires()) {
            var name = requirement.moduleName();
            required.add(name);
            if (system.find(name).isPresent()) {
                continue;
            }
            var entry = modulePath.find(name);
            if (entry.isEmpty()) {
                var available = new TreeSet<String>();
                modulePath.entries().forEach(candidate -> available.add(candidate.moduleName()));
                problems.add(Problem.error(requirement.location(), "module " + name
                        + " not found: no declared dependency provides it (resolved modules: " + available + ")"));
            } else if (!entry.get().compile()) {
                problems.add(Problem.error(requirement.location(), "module " + name + " is provided by "
                        + entry.get().origin() + ", which is only a runtime dependency"));
            }
        }
        for (var entry : modulePath.entries()) {
            if (entry.direct() && !required.contains(entry.moduleName())) {
                problems.add(Problem.warning(entry.location(), entry.origin() + " provides module "
                        + entry.moduleName() + ", which module-info.java does not require"));
            }
        }
    }
}
