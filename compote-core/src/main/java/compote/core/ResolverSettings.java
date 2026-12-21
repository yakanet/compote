package compote.core;

import java.net.URI;
import java.nio.file.Path;
import java.util.List;

/**
 * Where dependencies come from.
 *
 * @param localRepository    the local cache, laid out like a Maven repository and shared with Maven
 * @param remoteRepositories the repositories to download from, tried in order
 */
public record ResolverSettings(Path localRepository, List<URI> remoteRepositories) {

    private static final URI MAVEN_CENTRAL = URI.create("https://repo.maven.apache.org/maven2/");

    public ResolverSettings {
        localRepository = localRepository.toAbsolutePath().normalize();
        remoteRepositories = remoteRepositories.stream().map(ResolverSettings::asDirectory).toList();
    }

    /** {@code ~/.m2/repository}, or {@code -Dmaven.repo.local}, with Maven Central. */
    public static ResolverSettings defaults() {
        String override = System.getProperty("maven.repo.local");
        Path local = Path.of(System.getProperty("user.home"), ".m2", "repository");
        if (override != null && !override.isBlank()) {
            local = Path.of(override);
        }
        return new ResolverSettings(local, List.of(MAVEN_CENTRAL));
    }

    /** Relative artifact paths resolve under the repository only when its URI ends with a slash. */
    private static URI asDirectory(URI uri) {
        if (uri.toString().endsWith("/")) {
            return uri;
        }
        return URI.create(uri + "/");
    }
}
