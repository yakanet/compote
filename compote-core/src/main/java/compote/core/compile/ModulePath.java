package compote.core.compile;

import compote.core.Compote;
import compote.core.Problem;
import compote.core.SourceLocation;
import compote.core.config.ModuleConfig;
import compote.core.internal.Problems;
import compote.core.resolve.DependencyResolver.ResolvedArtifact;
import compote.core.resolve.DependencyResolver.Scope;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Optional;

/**
 * The modules a module is compiled and run against, and where each one comes from. Both module
 * paths are derived from this one value, so that they cannot disagree.
 *
 * @param entries the modules, in module path order; build it with {@link #of}, which rejects a
 *                module provided twice
 */
public record ModulePath(List<Entry> entries) {

    /**
     * One module of the path.
     *
     * @param origin    what brought it in, for messages: Compote itself or Maven coordinates
     * @param location  the declaration that brought it in, or {@code null}
     * @param direct    whether the module-info declares it itself
     * @param compile   whether it is on the compile module path
     * @param runtime   whether it is on the runtime module path
     */
    public record Entry(String moduleName, Path path, String origin, SourceLocation location, boolean direct,
                        boolean compile, boolean runtime) {
    }

    public ModulePath {
        entries = List.copyOf(entries);
    }

    /**
     * The modules shipped with Compote, needed at runtime only when required without
     * {@code static}, then every resolved jar. Two jars providing the same module are an error.
     */
    public static ModulePath of(ModuleConfig config, List<ShippedModule> shipped, List<ResolvedArtifact> artifacts,
                                Problems problems) {
        var entries = new ArrayList<Entry>();
        var byModule = new HashMap<String, Entry>();
        for (var module : shipped) {
            var atRuntime = config.requirement(module.name())
                    .filter(requirement -> !requirement.isStatic())
                    .isPresent();
            var entry = new Entry(module.name(), module.location(), Compote.NAME, null, false, true, atRuntime);
            entries.add(entry);
            byModule.put(entry.moduleName(), entry);
        }
        for (var artifact : artifacts) {
            if (artifact.file() == null) {
                continue;
            }
            var entry = new Entry(artifact.moduleName(), artifact.file(), artifact.coordinates().toString(),
                    artifact.root().location(), artifact.direct(), artifact.scope() == Scope.COMPILE, true);
            var previous = byModule.putIfAbsent(entry.moduleName(), entry);
            if (previous != null) {
                problems.add(Problem.error(entry.location(), "module " + entry.moduleName() + " is provided by both "
                        + previous.origin() + " and " + entry.origin()));
                continue;
            }
            entries.add(entry);
        }
        return new ModulePath(entries);
    }

    Optional<Entry> find(String moduleName) {
        return entries.stream().filter(entry -> entry.moduleName().equals(moduleName)).findFirst();
    }

    public List<Path> compilePath() {
        return entries.stream().filter(Entry::compile).map(Entry::path).toList();
    }

    public List<Path> runtimePath() {
        return entries.stream().filter(Entry::runtime).map(Entry::path).toList();
    }
}
