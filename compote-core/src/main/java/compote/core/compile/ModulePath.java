package compote.core.compile;

import compote.core.Compote;
import compote.core.Problem;
import compote.core.SourceLocation;
import compote.core.internal.Problems;
import compote.core.resolve.DependencyResolver.ResolvedArtifact;
import compote.core.resolve.DependencyResolver.Scope;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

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
     * The modules shipped with Compote, needed at runtime only when {@code shippedAtRuntime} names
     * them; then {@code projectModules}, the project modules the module requires, directly or
     * not; then every resolved jar. A module provided twice is an error.
     */
    public static ModulePath of(List<ShippedModule> shipped, Set<String> shippedAtRuntime, List<Entry> projectModules,
                                List<ResolvedArtifact> artifacts, Problems problems) {
        var entries = new LinkedHashMap<String, Entry>();
        for (var module : shipped) {
            add(entries, new Entry(module.name(), module.location(), Compote.NAME, null, false, true,
                    shippedAtRuntime.contains(module.name())), problems);
        }
        projectModules.forEach(entry -> add(entries, entry, problems));
        for (var artifact : artifacts) {
            if (artifact.file() != null) {
                add(entries, new Entry(artifact.moduleName(), artifact.file(), artifact.coordinates().toString(),
                        artifact.root().location(), artifact.direct(), artifact.scope() == Scope.COMPILE, true), problems);
            }
        }
        return new ModulePath(List.copyOf(entries.values()));
    }

    private static void add(Map<String, Entry> entries, Entry entry, Problems problems) {
        var previous = entries.putIfAbsent(entry.moduleName(), entry);
        if (previous != null) {
            problems.add(Problem.error(entry.location(), "module " + entry.moduleName() + " is provided by both "
                    + previous.origin() + " and " + entry.origin()));
        }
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

    /** The names of the modules on the compile path, sorted. */
    public List<String> compileModules() {
        return entries.stream().filter(Entry::compile).map(Entry::moduleName).sorted().toList();
    }

    /** The names of the modules on the runtime path, sorted. */
    public List<String> runtimeModules() {
        return entries.stream().filter(Entry::runtime).map(Entry::moduleName).sorted().toList();
    }
}
