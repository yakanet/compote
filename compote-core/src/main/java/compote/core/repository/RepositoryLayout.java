package compote.core.repository;

import compote.core.config.Coordinates;

/** Where an artifact lives in a Maven repository, remote or local: both share one layout. */
public final class RepositoryLayout {

    private RepositoryLayout() {
    }

    /** {@code com/google/guava/guava/33.0.0-jre/guava-33.0.0-jre.jar}, with {@code -classifier} when there is one. */
    public static String path(Coordinates coordinates, String classifier, String extension) {
        var path = new StringBuilder()
                .append(coordinates.groupId().replace('.', '/')).append('/')
                .append(coordinates.artifactId()).append('/')
                .append(coordinates.version()).append('/')
                .append(coordinates.artifactId()).append('-').append(coordinates.version());
        if (!classifier.isEmpty()) {
            path.append('-').append(classifier);
        }
        return path.append('.').append(extension).toString();
    }

    public static String pom(Coordinates coordinates) {
        return path(coordinates, "", "pom");
    }
}
