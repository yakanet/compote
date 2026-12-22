package compote.core.pom;

import compote.core.SourceLocation;
import compote.core.config.Coordinates;
import compote.core.config.LibraryId;
import compote.core.internal.Memo;
import compote.core.internal.Parallel;
import compote.core.repository.ArtifactStore;
import compote.core.repository.RepositoryLayout;
import compote.core.repository.ResolutionException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * Builds effective POMs, the subset of Maven's model building that dependency resolution needs:
 * parent inheritance, active profiles, property interpolation, BOM imports and dependency
 * management. Anything else that would change the dependencies is reported as an error.
 */
public final class PomResolver {

    private final ArtifactStore store;
    private final Memo<Coordinates, Pom> poms = new Memo<>();
    private final Memo<Coordinates, EffectivePom> effectivePoms = new Memo<>();

    public PomResolver(ArtifactStore store) {
        this.store = store;
    }

    /**
     * The effective POM of {@code coordinates}.
     *
     * @throws ResolutionException if a POM is missing or uses something resolution does not handle
     */
    public EffectivePom effective(Coordinates coordinates) {
        return effectivePoms.get(coordinates, this::build);
    }

    private Pom pom(Coordinates coordinates) {
        return poms.get(coordinates, key -> PomParser.parse(store.fetch(RepositoryLayout.pom(key))));
    }

    /** A POM of the lineage with the profiles active in it. */
    private record Layer(Pom pom, List<Pom.Profile> profiles) {
    }

    private EffectivePom build(Coordinates requested) {
        var child = pom(requested);
        var childLocation = SourceLocation.ofFile(child.file());
        if (child.relocation() != null) {
            throw new ResolutionException(requested + " was relocated to " + child.relocation()
                    + "; declare the new coordinates instead", childLocation);
        }
        var layers = lineage(requested, child).stream()
                .map(pom -> new Layer(pom, ProfileActivation.activeProfiles(pom)))
                .toList();

        var properties = new HashMap<String, String>();
        for (var layer : layers) {
            properties.putAll(layer.pom.properties());
            layer.profiles.forEach(profile -> properties.putAll(profile.properties()));
        }
        var parent = child.parent();
        var groupId = valueOr(child.groupId(), parentValue(parent, Pom.Parent::groupId));
        var version = valueOr(child.version(), parentValue(parent, Pom.Parent::version));
        if (groupId == null || version == null) {
            throw new ResolutionException("the POM declares no groupId or version, and has no parent to inherit them",
                    childLocation);
        }
        putProjectProperties(properties, groupId, child.artifactId(), version, parent);
        var values = new Interpolator(properties);
        var coordinates = new Coordinates(
                values.apply(groupId, childLocation), child.artifactId(), values.apply(version, childLocation));

        var dependencies = new LinkedHashMap<String, EffectivePom.Dependency>();
        var managed = new LinkedHashMap<String, EffectivePom.Dependency>();
        for (var layer : layers) {
            putAll(dependencies, layer.pom.dependencies(), layer.pom, values);
            putAll(managed, layer.pom.managedDependencies(), layer.pom, values);
            for (var profile : layer.profiles) {
                putAll(dependencies, profile.dependencies(), layer.pom, values);
                putAll(managed, profile.managedDependencies(), layer.pom, values);
            }
        }
        importBoms(managed);

        var resolved = new ArrayList<EffectivePom.Dependency>();
        for (var dependency : dependencies.values()) {
            resolved.add(manage(dependency, managed.get(dependency.managementKey())));
        }
        var packaging = valueOr(values.apply(child.packaging(), childLocation), "jar");
        return new EffectivePom(coordinates, packaging, resolved, Collections.unmodifiableMap(managed));
    }

    /** The POM and its parents, farthest first. */
    private List<Pom> lineage(Coordinates requested, Pom child) {
        var lineage = new ArrayList<Pom>();
        var seen = new HashSet<Coordinates>();
        seen.add(requested);
        var current = child;
        lineage.add(current);
        while (current.parent() != null) {
            var parent = current.parent();
            var location = new SourceLocation(current.file(), parent.line(), 0);
            if (isMissingOrExpression(parent.groupId()) || isMissingOrExpression(parent.artifactId())
                    || isMissingOrExpression(parent.version())) {
                throw new ResolutionException("the parent must be declared with literal groupId, artifactId and version",
                        location);
            }
            var coordinates = new Coordinates(parent.groupId(), parent.artifactId(), parent.version());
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
        for (var prefix : List.of("project.", "pom.")) {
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
        for (var written : source) {
            var dependency = interpolate(written, pom, values);
            target.put(dependency.managementKey(), dependency);
        }
    }

    private static EffectivePom.Dependency interpolate(Pom.Dependency written, Pom pom, Interpolator values) {
        var location = new SourceLocation(pom.file(), written.line(), 0);
        var groupId = values.apply(written.groupId(), location);
        var artifactId = values.apply(written.artifactId(), location);
        if (valueOr(groupId, null) == null || valueOr(artifactId, null) == null) {
            throw new ResolutionException("a dependency must declare groupId and artifactId", location);
        }
        var type = valueOr(values.apply(written.type(), location), "jar");
        var classifier = valueOr(values.apply(written.classifier(), location), defaultClassifier(type));
        return new EffectivePom.Dependency(
                new LibraryId(groupId, artifactId, classifier),
                values.lenient(written.version(), location),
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
        var imports = managed.values().stream()
                .filter(dependency -> "import".equals(dependency.scope()))
                .toList();
        for (var bom : imports) {
            managed.remove(bom.managementKey());
            if (bom.version() == null) {
                throw new ResolutionException("an imported BOM must declare its version", bom.location());
            }
            checkVersion(bom.version(), bom.location());
        }
        var imported = Parallel.map(imports, bom -> effective(bom.coordinates()).managed());
        for (var entries : imported) {
            entries.forEach(managed::putIfAbsent);
        }
    }

    /**
     * Applies dependency management. Only a dependency consumers follow needs a version: an
     * unresolved one fails there, at the POM line it comes from.
     */
    private static EffectivePom.Dependency manage(EffectivePom.Dependency dependency, EffectivePom.Dependency management) {
        var version = dependency.version();
        var versionLocation = dependency.location();
        var scope = dependency.scope();
        var exclusions = new ArrayList<String>(dependency.exclusions());
        if (management != null) {
            if (valueOr(version, null) == null) {
                version = management.version();
                versionLocation = management.location();
            }
            scope = valueOr(scope, management.scope());
            exclusions.addAll(management.exclusions());
        }
        var managed = new EffectivePom.Dependency(dependency.id(), version, dependency.type(), valueOr(scope, "compile"),
                dependency.optional(), List.copyOf(exclusions), dependency.location());
        if (managed.isFollowed()) {
            if (valueOr(version, null) == null) {
                throw new ResolutionException("no version for " + dependency.id()
                        + ", neither on the dependency nor in dependencyManagement", dependency.location());
            }
            checkVersion(version, versionLocation);
        }
        return managed;
    }

    /** A version that is used: resolved, and of a form resolution supports. */
    static void checkVersion(String version, SourceLocation location) {
        Interpolator.requireResolved(version, location);
        var reason = Coordinates.unsupportedVersion(version);
        if (reason.isPresent()) {
            throw new ResolutionException(reason.get(), location);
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
