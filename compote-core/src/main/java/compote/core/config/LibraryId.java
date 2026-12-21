package compote.core.config;

/**
 * A library regardless of its version. Version conflicts are settled per library id.
 *
 * @param classifier the classifier, empty for the main artifact
 */
public record LibraryId(String groupId, String artifactId, String classifier) {

    public Coordinates at(String version) {
        return new Coordinates(groupId, artifactId, version);
    }

    /** Whether an exclusion written {@code group:artifact}, either part possibly {@code *}, covers this library. */
    public boolean matches(String exclusion) {
        var colon = exclusion.indexOf(':');
        var group = exclusion.substring(0, colon);
        var artifact = exclusion.substring(colon + 1);
        return (group.equals("*") || group.equals(groupId)) && (artifact.equals("*") || artifact.equals(artifactId));
    }

    @Override
    public String toString() {
        if (classifier.isEmpty()) {
            return groupId + ":" + artifactId;
        }
        return groupId + ":" + artifactId + ":" + classifier;
    }
}
