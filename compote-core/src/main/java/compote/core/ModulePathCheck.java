package compote.core;

import java.lang.module.ModuleFinder;
import java.util.HashSet;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

/**
 * Checks that the {@code requires} of a module and its {@code @Dependency} declarations agree,
 * before javac reports the same mistakes less clearly.
 */
final class ModulePathCheck {

    private ModulePathCheck() {
    }

    static void check(ModuleConfig config, ModulePath modulePath, Problems problems) {
        Set<String> required = new HashSet<>();
        ModuleFinder system = ModuleFinder.ofSystem();
        for (ModuleConfig.Requirement requirement : config.requires()) {
            String name = requirement.moduleName();
            required.add(name);
            if (system.find(name).isPresent()) {
                continue;
            }
            Optional<ModulePath.Entry> entry = modulePath.find(name);
            if (entry.isEmpty()) {
                TreeSet<String> available = new TreeSet<>();
                modulePath.entries().forEach(candidate -> available.add(candidate.moduleName()));
                problems.add(Problem.error(requirement.location(), "module " + name
                        + " not found: no declared dependency provides it (resolved modules: " + available + ")"));
            } else if (!entry.get().compile()) {
                problems.add(Problem.error(requirement.location(), "module " + name + " is provided by "
                        + entry.get().origin() + ", which is only a runtime dependency"));
            }
        }
        for (ModulePath.Entry entry : modulePath.entries()) {
            if (entry.direct() && !required.contains(entry.moduleName())) {
                problems.add(Problem.warning(entry.location(), entry.origin() + " provides module "
                        + entry.moduleName() + ", which module-info.java does not require"));
            }
        }
    }
}
