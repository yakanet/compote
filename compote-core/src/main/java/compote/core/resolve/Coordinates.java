package compote.core.resolve;

import java.util.Arrays;
import java.util.Optional;

/** Maven coordinates of a published module: {@code group:artifact:version}. */
public record Coordinates(String groupId, String artifactId, String version) {

    /**
     * Parses {@code group:artifact:version}.
     *
     * @throws IllegalArgumentException with a message fit for the user when the text is not in that form
     */
    public static Coordinates parse(String text) {
        String[] parts = text.split(":", -1);
        if (parts.length != 3 || Arrays.stream(parts).anyMatch(Coordinates::isInvalidPart)) {
            throw new IllegalArgumentException("expected group:artifact:version, found: " + text);
        }
        return new Coordinates(parts[0], parts[1], parts[2]);
    }

    /**
     * Why resolution cannot use {@code version}, if it cannot: version ranges and snapshots need
     * repository metadata, which resolution does not read.
     */
    public static Optional<String> unsupportedVersion(String version) {
        if (version.startsWith("[") || version.startsWith("(")) {
            return Optional.of("version ranges are not supported: " + version);
        }
        if (version.endsWith("-SNAPSHOT")) {
            return Optional.of("SNAPSHOT versions are not supported: " + version);
        }
        return Optional.empty();
    }

    private static boolean isInvalidPart(String part) {
        return part.isEmpty() || part.chars().anyMatch(Character::isWhitespace);
    }

    public LibraryId id() {
        return new LibraryId(groupId, artifactId, "");
    }

    @Override
    public String toString() {
        return groupId + ":" + artifactId + ":" + version;
    }
}
