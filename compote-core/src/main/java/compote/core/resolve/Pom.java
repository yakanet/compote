package compote.core.resolve;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/**
 * A POM as written: values are not interpolated and nothing is inherited yet. Only what
 * dependency resolution needs is kept.
 *
 * @param groupId  the group, or {@code null} when inherited from the parent
 * @param version  the version, or {@code null} when inherited from the parent
 * @param parent   the parent, or {@code null}
 * @param packaging the packaging, or {@code null} for the default {@code jar}
 * @param relocation where the artifact moved, as written, or {@code null}
 */
record Pom(
        Path file,
        String groupId,
        String artifactId,
        String version,
        Parent parent,
        String packaging,
        Map<String, String> properties,
        List<Dependency> dependencies,
        List<Dependency> managedDependencies,
        List<Profile> profiles,
        String relocation) {

    record Parent(String groupId, String artifactId, String version, int line) {
    }

    /**
     * A {@code <dependency>} element. Every field but {@code groupId} and {@code artifactId} may be
     * {@code null} when not written.
     *
     * @param exclusions {@code group:artifact} patterns, either part possibly {@code *}
     */
    record Dependency(
            String groupId,
            String artifactId,
            String version,
            String type,
            String classifier,
            String scope,
            String optional,
            List<String> exclusions,
            int line) {
    }

    /**
     * A {@code <profile>} element.
     *
     * @param activation how it is activated, or {@code null} when it has no {@code <activation>}
     */
    record Profile(
            Activation activation,
            Map<String, String> properties,
            List<Dependency> dependencies,
            List<Dependency> managedDependencies) {
    }

    /**
     * A profile's activation conditions; all present conditions must hold.
     *
     * @param jdk           the {@code <jdk>} condition, or {@code null}
     * @param property      the {@code <property><name>}, possibly negated with {@code !}, or {@code null}
     * @param propertyValue the {@code <property><value>}, or {@code null}
     * @param osOrFile      whether an {@code <os>} or {@code <file>} condition is present
     */
    record Activation(boolean activeByDefault, String jdk, String property, String propertyValue, boolean osOrFile) {
    }
}
