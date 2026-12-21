package compote.core.resolve;

import compote.core.SourceLocation;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/**
 * Builds effective POMs, the subset of Maven's model building that dependency resolution needs:
 * parent inheritance, active profiles, property interpolation, BOM imports and dependency
 * management. Anything else that would change the dependencies is reported as an error.
 */
final class PomResolver {

    private final ArtifactStore store;
    private final Memo<Coordinates, Pom> poms = new Memo<>();
    private final Memo<Coordinates, EffectivePom> effectivePoms = new Memo<>();

    PomResolver(ArtifactStore store) {
        this.store = store;
    }

    /**
     * The effective POM of {@code coordinates}.
     *
     * @throws ResolutionException if a POM is missing or uses something resolution does not handle
     */
    EffectivePom effective(Coordinates coordinates) {
        return effectivePoms.get(coordinates, this::build);
    }

    private Pom pom(Coordinates coordinates) {
        return poms.get(coordinates, key -> PomParser.parse(store.fetch(RepositoryLayout.pom(key))));
    }

    /** A POM of the lineage with the profiles active in it. */
    private record Layer(Pom pom, List<Pom.Profile> profiles) {
    }

    private EffectivePom build(Coordinates requested) {
        Pom child = pom(requested);
        SourceLocation childLocation = SourceLocation.ofFile(child.file());
        if (child.relocation() != null) {
            throw new ResolutionException(requested + " was relocated to " + child.relocation()
                    + "; declare the new coordinates instead", childLocation);
        }
        List<Layer> layers = lineage(requested, child).stream()
                .map(pom -> new Layer(pom, ProfileActivation.activeProfiles(pom)))
                .toList();

        Map<String, String> properties = new HashMap<>();
        for (Layer layer : layers) {
            properties.putAll(layer.pom.properties());
            layer.profiles.forEach(profile -> properties.putAll(profile.properties()));
        }
        Pom.Parent parent = child.parent();
        String groupId = valueOr(child.groupId(), parentValue(parent, Pom.Parent::groupId));
        String version = valueOr(child.version(), parentValue(parent, Pom.Parent::version));
        if (groupId == null || version == null) {
            throw new ResolutionException("the POM declares no groupId or version, and has no parent to inherit them",
                    childLocation);
        }
        putProjectProperties(properties, groupId, child.artifactId(), version, parent);
        Interpolator values = new Interpolator(properties);
        Coordinates coordinates = new Coordinates(
                values.apply(groupId, childLocation), child.artifactId(), values.apply(version, childLocation));

        Map<String, EffectivePom.Dependency> dependencies = new LinkedHashMap<>();
        Map<String, EffectivePom.Dependency> managed = new LinkedHashMap<>();
        for (Layer layer : layers) {
            putAll(dependencies, layer.pom.dependencies(), layer.pom, values);
            putAll(managed, layer.pom.managedDependencies(), layer.pom, values);
            for (Pom.Profile profile : layer.profiles) {
                putAll(dependencies, profile.dependencies(), layer.pom, values);
                putAll(managed, profile.managedDependencies(), layer.pom, values);
            }
        }
        importBoms(managed);

        List<EffectivePom.Dependency> resolved = new ArrayList<>();
        for (EffectivePom.Dependency dependency : dependencies.values()) {
            resolved.add(manage(dependency, managed.get(dependency.managementKey())));
        }
        String packaging = valueOr(values.apply(child.packaging(), childLocation), "jar");
        return new EffectivePom(coordinates, packaging, resolved, Collections.unmodifiableMap(managed));
    }

    /** The POM and its parents, farthest first. */
    private List<Pom> lineage(Coordinates requested, Pom child) {
        List<Pom> lineage = new ArrayList<>();
        Set<Coordinates> seen = new HashSet<>();
        seen.add(requested);
        Pom current = child;
        lineage.add(current);
        while (current.parent() != null) {
            Pom.Parent parent = current.parent();
            SourceLocation location = new SourceLocation(current.file(), parent.line(), 0);
            if (isMissingOrExpression(parent.groupId()) || isMissingOrExpression(parent.artifactId())
                    || isMissingOrExpression(parent.version())) {
                throw new ResolutionException("the parent must be declared with literal groupId, artifactId and version",
                        location);
            }
            Coordinates coordinates = new Coordinates(parent.groupId(), parent.artifactId(), parent.version());
            if (!seen.add(coordinates)) {
                throw new ResolutionException("parent POMs form a cycle at " + coordinates, location);
            }
            current = pom(coordinates);
            lineage.add(current);
        }
        Collections.reverse(lineage);
        return lineage;
    }

    private static boolean isMissingOrExpression(String value) {
        return value == null || value.contains("${");
    }

    private static String parentValue(Pom.Parent parent, Function<Pom.Parent, String> value) {
        if (parent == null) {
            return null;
        }
        return value.apply(parent);
    }

    private static void putProjectProperties(
            Map<String, String> properties, String groupId, String artifactId, String version, Pom.Parent parent) {
        for (String prefix : List.of("project.", "pom.")) {
            properties.put(prefix + "groupId", groupId);
            properties.put(prefix + "artifactId", artifactId);
            properties.put(prefix + "version", version);
            if (parent != null) {
                properties.put(prefix + "parent.groupId", parent.groupId());
                properties.put(prefix + "parent.artifactId", parent.artifactId());
                properties.put(prefix + "parent.version", parent.version());
            }
        }
    }

    /** Interpolates and adds dependencies; a later POM in the lineage overrides an earlier one. */
    private static void putAll(
            Map<String, EffectivePom.Dependency> target, List<Pom.Dependency> source, Pom pom, Interpolator values) {
        for (Pom.Dependency written : source) {
            EffectivePom.Dependency dependency = interpolate(written, pom, values);
            target.put(dependency.managementKey(), dependency);
        }
    }

    private static EffectivePom.Dependency interpolate(Pom.Dependency written, Pom pom, Interpolator values) {
        SourceLocation location = new SourceLocation(pom.file(), written.line(), 0);
        String groupId = values.apply(written.groupId(), location);
        String artifactId = values.apply(written.artifactId(), location);
        if (valueOr(groupId, null) == null || valueOr(artifactId, null) == null) {
            throw new ResolutionException("a dependency must declare groupId and artifactId", location);
        }
        String type = valueOr(values.apply(written.type(), location), "jar");
        String classifier = valueOr(values.apply(written.classifier(), location), defaultClassifier(type));
        return new EffectivePom.Dependency(
                new LibraryId(groupId, artifactId, classifier),
                values.apply(written.version(), location),
                type,
                values.apply(written.scope(), location),
                "true".equals(values.apply(written.optional(), location)),
                written.exclusions().stream().map(exclusion -> values.apply(exclusion, location)).toList(),
                location);
    }

    /**
     * Replaces each {@code import} entry by the dependency management of the BOM it names; entries
     * declared explicitly win, then earlier imports. BOMs are resolved in parallel.
     */
    private void importBoms(Map<String, EffectivePom.Dependency> managed) {
        List<EffectivePom.Dependency> imports = managed.values().stream()
                .filter(dependency -> "import".equals(dependency.scope()))
                .toList();
        for (EffectivePom.Dependency bom : imports) {
            managed.remove(bom.managementKey());
            if (bom.version() == null) {
                throw new ResolutionException("an imported BOM must declare its version", bom.location());
            }
            checkVersion(bom.version(), bom.location());
        }
        List<Map<String, EffectivePom.Dependency>> imported =
                Parallel.map(imports, bom -> effective(bom.coordinates()).managed());
        for (Map<String, EffectivePom.Dependency> entries : imported) {
            entries.forEach(managed::putIfAbsent);
        }
    }

    private static EffectivePom.Dependency manage(EffectivePom.Dependency dependency, EffectivePom.Dependency management) {
        String version = dependency.version();
        String scope = dependency.scope();
        List<String> exclusions = new ArrayList<>(dependency.exclusions());
        if (management != null) {
            version = valueOr(version, management.version());
            scope = valueOr(scope, management.scope());
            exclusions.addAll(management.exclusions());
        }
        if (valueOr(version, null) == null) {
            throw new ResolutionException("no version for " + dependency.id()
                    + ", neither on the dependency nor in dependencyManagement", dependency.location());
        }
        checkVersion(version, dependency.location());
        return new EffectivePom.Dependency(dependency.id(), version, dependency.type(), valueOr(scope, "compile"),
                dependency.optional(), List.copyOf(exclusions), dependency.location());
    }

    /** Version ranges and snapshots need repository metadata, which resolution does not read. */
    static void checkVersion(String version, SourceLocation location) {
        if (version.startsWith("[") || version.startsWith("(")) {
            throw new ResolutionException("version ranges are not supported: " + version, location);
        }
        if (version.endsWith("-SNAPSHOT")) {
            throw new ResolutionException("SNAPSHOT versions are not supported: " + version, location);
        }
    }

    private static String defaultClassifier(String type) {
        return switch (type) {
            case "test-jar" -> "tests";
            case "ejb-client" -> "client";
            case "java-source" -> "sources";
            case "javadoc" -> "javadoc";
            default -> "";
        };
    }

    /** {@code value}, unless it is null or empty after interpolation. */
    private static String valueOr(String value, String fallback) {
        if (value == null || value.isEmpty()) {
            return fallback;
        }
        return value;
    }
}
