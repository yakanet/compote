package compote.core.resolve;

import compote.core.Problem;
import compote.core.SourceLocation;
import java.lang.module.FindException;
import java.lang.module.ModuleDescriptor;
import java.lang.module.ModuleFinder;
import java.lang.module.ModuleReference;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.stream.Collectors;

/**
 * Resolves the transitive dependencies of a module.
 *
 * <p>Rules, in order:
 * <ul>
 *   <li>a direct dependency (a {@code @Dependency}) keeps the version it declares;</li>
 *   <li>otherwise the highest version requested anywhere in the graph wins, whatever its depth;</li>
 *   <li>{@code compile} and {@code runtime} dependencies are transitive, {@code test},
 *       {@code provided}, {@code system} and optional ones are not; exclusions apply to the
 *       subtree below the dependency that declares them;</li>
 *   <li>a library reached through a {@code compile} path is a compile dependency, otherwise a
 *       runtime one.</li>
 * </ul>
 *
 * <p>Choosing a higher version can remove dependencies that only an older version requested, so
 * the graph is walked again with the chosen versions until they no longer change. Each level of
 * the walk fetches its POMs in parallel, on virtual threads, and every POM read starts fetching
 * its children's POMs at once, so that the walk mostly finds them ready.
 */
public final class DependencyResolver {

    private static final Set<String> TRANSITIVE_SCOPES = Set.of("compile", "runtime");
    private static final int MAX_PASSES = 20;

    private final ArtifactStore store;
    private final PomResolver poms;

    public DependencyResolver(ArtifactStore store) {
        this.store = store;
        this.poms = new PomResolver(store);
    }

    /** A dependency declared by the module being built. */
    public record Root(Coordinates coordinates, SourceLocation location) {
    }

    public enum Scope { COMPILE, RUNTIME }

    /**
     * One resolved library.
     *
     * @param file       the jar, or {@code null} for a library published as a POM only
     * @param moduleName the module the jar provides, or {@code null} without a jar
     * @param root       the declared dependency that brought it in
     * @param path       the libraries between {@code root} and this one, {@code root} first
     */
    public record ResolvedArtifact(
            Coordinates coordinates, Scope scope, Path file, String moduleName, Root root, List<Coordinates> path) {

        /** Whether the module declares this dependency itself. */
        public boolean direct() {
            return path.isEmpty();
        }
    }

    /** The resolved libraries, sorted by coordinates, and every problem met. */
    public record Resolution(List<ResolvedArtifact> artifacts, List<Problem> problems) {
    }

    public Resolution resolve(List<Root> declared) {
        List<Problem> problems = new ArrayList<>();
        List<Root> roots = new ArrayList<>();
        Map<LibraryId, String> direct = new HashMap<>();
        for (Root root : declared) {
            String previous = direct.putIfAbsent(root.coordinates().id(), root.coordinates().version());
            if (previous != null) {
                problems.add(Problem.error(root.location(), root.coordinates().id() + " is declared twice"));
                continue;
            }
            try {
                PomResolver.checkVersion(root.coordinates().version(), root.location());
                roots.add(root);
            } catch (ResolutionException e) {
                problems.add(Problem.error(root.location(), e.getMessage()));
            }
        }

        try (ExecutorService prefetch = Executors.newVirtualThreadPerTaskExecutor()) {
            Map<LibraryId, String> selected = new HashMap<>(direct);
            Pass pass = null;
            for (int count = 1; count <= MAX_PASSES; count++) {
                pass = new Pass(selected, prefetch);
                pass.walk(roots);
                Map<LibraryId, String> next = pass.selection(direct);
                pass.versions.keySet().retainAll(next.keySet());
                if (next.equals(pass.versions)) {
                    break;
                }
                if (count == MAX_PASSES) {
                    problems.add(Problem.error(null, "dependency versions did not settle after " + MAX_PASSES + " passes"));
                }
                selected = next;
            }
            problems.addAll(pass.problems);
            return new Resolution(fetchFiles(pass, problems), problems);
        }
    }

    /** Downloads the jars of the final selection, in parallel, and reads the module each one provides. */
    private List<ResolvedArtifact> fetchFiles(Pass pass, List<Problem> problems) {
        List<Map.Entry<LibraryId, Reach>> reached = pass.reached.entrySet().stream()
                .sorted(Comparator.comparing(entry -> entry.getKey().toString()))
                .toList();
        List<Outcome<ResolvedArtifact>> outcomes = Parallel.map(reached, entry -> {
            Reach reach = entry.getValue();
            Coordinates coordinates = entry.getKey().at(pass.versions.get(entry.getKey()));
            try {
                return Outcome.of(artifact(entry.getKey(), coordinates, reach));
            } catch (ResolutionException e) {
                return Outcome.failed(e);
            }
        });
        List<ResolvedArtifact> artifacts = new ArrayList<>();
        for (int i = 0; i < reached.size(); i++) {
            Outcome<ResolvedArtifact> outcome = outcomes.get(i);
            if (outcome.failure != null) {
                Reach reach = reached.get(i).getValue();
                Coordinates coordinates = reached.get(i).getKey().at(pass.versions.get(reached.get(i).getKey()));
                problems.add(problem(reach.root, reach.path, coordinates, outcome.failure));
            } else {
                artifacts.add(outcome.value);
            }
        }
        return artifacts;
    }

    private ResolvedArtifact artifact(LibraryId id, Coordinates coordinates, Reach reach) {
        if (reach.extension.equals("pom") || poms.effective(coordinates).packaging().equals("pom")) {
            return new ResolvedArtifact(coordinates, reach.scope, null, null, reach.root, reach.path);
        }
        Path file = store.fetch(RepositoryLayout.path(coordinates, id.classifier(), reach.extension));
        String moduleName;
        try {
            moduleName = ModuleFinder.of(file).findAll().stream()
                    .findFirst()
                    .map(ModuleReference::descriptor)
                    .map(ModuleDescriptor::name)
                    .orElseThrow(() -> new ResolutionException("no module found in " + file));
        } catch (FindException e) {
            throw new ResolutionException("cannot be used as a module: " + e.getMessage(), null, e);
        }
        return new ResolvedArtifact(coordinates, reach.scope, file, moduleName, reach.root, reach.path);
    }

    /** Problems are reported at the POM line at fault when there is one, else at the declared dependency. */
    private static Problem problem(Root root, List<Coordinates> path, Coordinates coordinates, ResolutionException e) {
        StringBuilder message = new StringBuilder("cannot resolve ").append(coordinates).append(": ").append(e.getMessage());
        if (!path.isEmpty()) {
            message.append(" (required by ")
                    .append(path.reversed().stream().map(Coordinates::toString).collect(Collectors.joining(" <- ")))
                    .append(')');
        }
        SourceLocation location = e.location();
        if (location == null) {
            location = root.location();
        }
        return Problem.error(location, message.toString());
    }

    /** How a library was first reached, and the strongest scope it was reached with. */
    private static final class Reach {

        Scope scope;
        final String extension;
        final Root root;
        final List<Coordinates> path;

        Reach(Scope scope, String extension, Root root, List<Coordinates> path) {
            this.scope = scope;
            this.extension = extension;
            this.root = root;
            this.path = path;
        }
    }

    private record Node(LibraryId id, String extension, Scope scope, Set<String> exclusions, Root root,
                        List<Coordinates> path) {

        VisitKey visitKey() {
            return new VisitKey(id, scope, exclusions);
        }
    }

    /** The walk below a node depends only on these. */
    private record VisitKey(LibraryId id, Scope scope, Set<String> exclusions) {
    }

    private record Outcome<T>(T value, ResolutionException failure) {

        static <T> Outcome<T> of(T value) {
            return new Outcome<>(value, null);
        }

        static <T> Outcome<T> failed(ResolutionException failure) {
            return new Outcome<>(null, failure);
        }
    }

    /** One walk of the graph with a given choice of versions. */
    private final class Pass {

        final Map<LibraryId, String> versions;
        final Map<LibraryId, List<String>> requested = new HashMap<>();
        final Map<LibraryId, Reach> reached = new LinkedHashMap<>();
        final List<Problem> problems = new ArrayList<>();
        private final ExecutorService prefetch;

        Pass(Map<LibraryId, String> selected, ExecutorService prefetch) {
            this.versions = new HashMap<>(selected);
            this.prefetch = prefetch;
        }

        void walk(List<Root> roots) {
            Set<VisitKey> visited = new HashSet<>();
            List<Node> frontier = new ArrayList<>();
            for (Root root : roots) {
                Node node = new Node(root.coordinates().id(), "jar", Scope.COMPILE, Set.of(), root, List.of());
                visited.add(node.visitKey());
                frontier.add(node);
            }
            while (!frontier.isEmpty()) {
                List<Outcome<EffectivePom>> outcomes = Parallel.map(frontier, this::effectivePom);
                List<Node> next = new ArrayList<>();
                for (int i = 0; i < frontier.size(); i++) {
                    Node node = frontier.get(i);
                    Outcome<EffectivePom> outcome = outcomes.get(i);
                    reach(node);
                    if (outcome.failure != null) {
                        problems.add(problem(node.root, node.path, node.id.at(versions.get(node.id)), outcome.failure));
                        continue;
                    }
                    for (EffectivePom.Dependency dependency : outcome.value.dependencies()) {
                        if (isFollowed(node, dependency)) {
                            Node child = follow(node, outcome.value.coordinates(), dependency);
                            if (visited.add(child.visitKey())) {
                                next.add(child);
                            }
                        }
                    }
                }
                frontier = next;
            }
        }

        /** Reads the node's POM, then starts reading its children's POMs in the background. */
        private Outcome<EffectivePom> effectivePom(Node node) {
            try {
                EffectivePom pom = poms.effective(node.id.at(versions.get(node.id)));
                for (EffectivePom.Dependency dependency : pom.dependencies()) {
                    if (isFollowed(node, dependency)) {
                        prefetch.execute(() -> prefetch(dependency.coordinates()));
                    }
                }
                return Outcome.of(pom);
            } catch (ResolutionException e) {
                return Outcome.failed(e);
            }
        }

        /** Failures are reported by the walk itself, if it still needs this POM. */
        private void prefetch(Coordinates coordinates) {
            try {
                poms.effective(coordinates);
            } catch (ResolutionException ignored) {
                // reported when the walk reaches this dependency
            }
        }

        private static boolean isFollowed(Node parent, EffectivePom.Dependency dependency) {
            if (dependency.optional() || !TRANSITIVE_SCOPES.contains(dependency.scope())) {
                return false;
            }
            for (String exclusion : parent.exclusions) {
                if (dependency.id().matches(exclusion)) {
                    return false;
                }
            }
            return true;
        }

        private Node follow(Node parent, Coordinates parentCoordinates, EffectivePom.Dependency dependency) {
            requested.computeIfAbsent(dependency.id(), id -> new ArrayList<>()).add(dependency.version());
            versions.putIfAbsent(dependency.id(), dependency.version());
            Scope scope = Scope.RUNTIME;
            if (parent.scope == Scope.COMPILE && dependency.scope().equals("compile")) {
                scope = Scope.COMPILE;
            }
            Set<String> exclusions = parent.exclusions;
            if (!dependency.exclusions().isEmpty()) {
                Set<String> merged = new HashSet<>(parent.exclusions);
                merged.addAll(dependency.exclusions());
                exclusions = Set.copyOf(merged);
            }
            List<Coordinates> path = new ArrayList<>(parent.path.size() + 1);
            path.addAll(parent.path);
            path.add(parentCoordinates);
            return new Node(dependency.id(), dependency.extension(), scope, exclusions, parent.root,
                    Collections.unmodifiableList(path));
        }

        private void reach(Node node) {
            Reach existing = reached.get(node.id);
            if (existing == null) {
                reached.put(node.id, new Reach(node.scope, node.extension, node.root, node.path));
            } else if (node.scope == Scope.COMPILE) {
                existing.scope = Scope.COMPILE;
            }
        }

        /** Direct dependencies keep their version; every other library takes the highest version requested. */
        Map<LibraryId, String> selection(Map<LibraryId, String> direct) {
            Map<LibraryId, String> selection = new HashMap<>();
            for (LibraryId id : reached.keySet()) {
                String version = direct.get(id);
                if (version == null) {
                    version = requested.get(id).stream()
                            .distinct()
                            .map(MavenVersion::of)
                            .max(Comparator.naturalOrder())
                            .orElseThrow()
                            .toString();
                }
                selection.put(id, version);
            }
            return selection;
        }
    }
}
