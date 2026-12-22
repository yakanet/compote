package compote.core.project;

import compote.core.BuildException;
import compote.core.Problem;
import compote.core.config.ModuleConfig;
import compote.core.config.ModuleConfig.ModuleReference;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Stream;

/**
 * The modules of a project, the {@code requires} between them, and the project modules each one
 * declares as an extension, which are built before it but never reach its module path.
 *
 * @param modules the modules, by name
 */
public record ModuleGraph(Map<String, ModuleConfig> modules) {

    public ModuleGraph {
        modules = Map.copyOf(modules);
    }

    /**
     * The graph of {@code configs}, whose names must differ.
     *
     * @throws BuildException naming both declarations of a module declared twice
     */
    public static ModuleGraph of(List<ModuleConfig> configs) {
        var modules = new TreeMap<String, ModuleConfig>();
        var problems = new ArrayList<Problem>();
        for (var config : configs) {
            var previous = modules.putIfAbsent(config.name(), config);
            if (previous != null) {
                problems.add(Problem.error(config.location(), "module " + config.name() + " is also declared in "
                        + previous.location().file()));
            }
        }
        for (var config : configs) {
            checkExists(config.extensionModules(), "@Extension", modules, problems);
            checkExists(config.testModules(), "@TestDependency", modules, problems);
        }
        if (!problems.isEmpty()) {
            throw new BuildException(problems);
        }
        return new ModuleGraph(modules);
    }

    private static void checkExists(List<ModuleReference> references, String annotation, Map<String, ModuleConfig> modules,
                                    List<Problem> problems) {
        for (var reference : references) {
            if (!modules.containsKey(reference.moduleName())) {
                problems.add(Problem.error(reference.location(), "no module " + reference.moduleName()
                        + " in this project; " + annotation + " names a module of the project, or Maven coordinates"
                        + " group:artifact:version"));
            }
        }
    }

    /**
     * The project modules the tests of {@code module} run with, in build order: those it requires,
     * directly or not, then those its {@code @TestDependency} name and the modules they require.
     */
    public List<ModuleConfig> testUpstream(ModuleConfig module, List<ModuleConfig> ordered) {
        var starts = new ArrayList<>(internalRequires(module));
        starts.addAll(module.testModules());
        return closure(starts, ordered).stream().filter(candidate -> !candidate.equals(module)).toList();
    }

    /**
     * The modules, each after the project modules it requires or declares as extensions;
     * otherwise by name, so that every build takes the same order.
     *
     * @throws BuildException with every {@code requires} or {@code @Extension} of a cycle, when there is one
     */
    public List<ModuleConfig> ordered() {
        var ordered = new LinkedHashSet<ModuleConfig>();
        var visiting = new ArrayList<ModuleReference>();
        for (var name : modules.keySet().stream().sorted().toList()) {
            visit(modules.get(name), ordered, new HashSet<>(), visiting);
        }
        return List.copyOf(ordered);
    }

    private void visit(ModuleConfig module, Set<ModuleConfig> ordered, Set<String> onPath, List<ModuleReference> path) {
        if (ordered.contains(module)) {
            return;
        }
        onPath.add(module.name());
        for (var edge : builtBefore(module)) {
            if (onPath.contains(edge.moduleName())) {
                throw cycle(edge, path);
            }
            path.add(edge);
            visit(modules.get(edge.moduleName()), ordered, onPath, path);
            path.removeLast();
        }
        onPath.remove(module.name());
        ordered.add(module);
    }

    /**
     * One problem per edge of the cycle that {@code closing} closes, each naming the whole cycle.
     * {@code path} holds the edges followed from the first module visited:
     * the cycle starts after the one reaching the module {@code closing} requires, or at the
     * beginning when that module is the first.
     */
    private static BuildException cycle(ModuleReference closing, List<ModuleReference> path) {
        var start = 0;
        for (var index = 0; index < path.size(); index++) {
            if (path.get(index).moduleName().equals(closing.moduleName())) {
                start = index + 1;
            }
        }
        var cycle = new ArrayList<>(path.subList(start, path.size()));
        cycle.add(closing);
        var names = new ArrayList<String>();
        names.add(closing.moduleName());
        cycle.forEach(edge -> names.add(edge.moduleName()));
        var message = "cycle between modules: " + String.join(" -> ", names);
        return new BuildException(cycle.stream().map(edge -> Problem.error(edge.location(), message)).toList());
    }

    /** The project modules {@code module} requires, directly or not, in build order. */
    public List<ModuleConfig> upstream(ModuleConfig module, List<ModuleConfig> ordered) {
        return closure(internalRequires(module), ordered);
    }

    /** The modules {@code starts} name and those they require, directly or not, in build order. */
    private List<ModuleConfig> closure(List<ModuleReference> starts, List<ModuleConfig> ordered) {
        var reached = new HashSet<String>();
        var pending = new ArrayList<>(starts);
        while (!pending.isEmpty()) {
            var edge = pending.removeLast();
            if (reached.add(edge.moduleName())) {
                pending.addAll(internalRequires(modules.get(edge.moduleName())));
            }
        }
        return ordered.stream().filter(candidate -> reached.contains(candidate.name())).toList();
    }

    /** The {@code requires} of {@code module} that name a module of the project. */
    private List<ModuleReference> internalRequires(ModuleConfig module) {
        return module.requires().stream()
                .filter(requirement -> modules.containsKey(requirement.moduleName()))
                .map(requirement -> new ModuleReference(requirement.moduleName(), requirement.location()))
                .toList();
    }

    /** The project modules built before {@code module}: those it requires, then those it declares as extensions. */
    private List<ModuleReference> builtBefore(ModuleConfig module) {
        return Stream.concat(internalRequires(module).stream(), module.extensionModules().stream()).toList();
    }
}
