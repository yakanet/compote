package compote.core.pom;

import compote.core.SourceLocation;
import compote.core.config.Coordinates;
import compote.core.config.LibraryId;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * A POM after inheritance, profiles, interpolation, BOM imports and dependency management:
 * what resolution reads to find an artifact's dependencies.
 *
 * @param managed the effective dependency management, by {@link Dependency#managementKey()}
 */
public record EffectivePom(Coordinates coordinates, String packaging, List<Dependency> dependencies,
                           Map<String, Dependency> managed) {

    /** The scopes whose dependencies the consumers of a POM depend on in turn. */
    private static final Set<String> FOLLOWED_SCOPES = Set.of("compile", "runtime");

    /**
     * A dependency of the POM. Before dependency management is applied, {@code version} and
     * {@code scope} may be {@code null}. A dependency that is not {@linkplain #isFollowed()
     * followed} may keep a version {@code null} or with an unresolved property: nothing reads it.
     *
     * @param exclusions {@code group:artifact} patterns, either part possibly {@code *}
     * @param location   the {@code <dependency>} element
     */
    public record Dependency(
            LibraryId id,
            String version,
            String type,
            String scope,
            boolean optional,
            List<String> exclusions,
            SourceLocation location) {

        private static final Set<String> JAR_TYPES =
                Set.of("jar", "test-jar", "bundle", "ejb", "ejb-client", "maven-plugin", "java-source", "javadoc");

        /** Whether the consumers of the POM depend on it in turn: compile or runtime scope, not optional. */
        public boolean isFollowed() {
            return !optional && FOLLOWED_SCOPES.contains(scope);
        }

        /** Maven identifies managed dependencies by group, artifact, type and classifier. */
        String managementKey() {
            return id.groupId() + ":" + id.artifactId() + ":" + type + ":" + id.classifier();
        }

        /** The file extension of the artifact, derived from its type. */
        public String extension() {
            if (JAR_TYPES.contains(type)) {
                return "jar";
            }
            return type;
        }

        public Coordinates coordinates() {
            return id.at(version);
        }
    }
}
