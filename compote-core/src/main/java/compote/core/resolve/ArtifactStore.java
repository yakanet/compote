package compote.core.resolve;

import compote.core.Compote;
import compote.core.ResolverSettings;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;

/**
 * Files of a local repository, downloaded from the remote repositories when missing.
 *
 * <p>Every download is checked against the SHA-1 published next to it, then moved into place
 * atomically, so that the local repository never holds a partial or corrupt file, even when
 * several builds share it. The checksum is fetched while the file downloads, and the file's
 * digest is computed as it streams. Callers run on virtual threads; a semaphore bounds the
 * connections opened to each host.
 */
public final class ArtifactStore implements AutoCloseable {

    private static final int CONNECTIONS_PER_HOST = 8;

    private final ResolverSettings settings;
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
    private final ConcurrentHashMap<String, Semaphore> connections = new ConcurrentHashMap<>();
    private final Memo<String, Path> files = new Memo<>();
    private HttpClient http;

    public ArtifactStore(ResolverSettings settings) {
        this.settings = settings;
    }

    /**
     * The local file at {@code relativePath}, downloaded first if needed.
     *
     * @throws ResolutionException if no repository has it, or the download fails or does not match its checksum
     */
    public Path fetch(String relativePath) {
        return files.get(relativePath, this::fetchOnce);
    }

    private Path fetchOnce(String relativePath) {
        Path local = settings.localRepository().resolve(relativePath);
        if (Files.isRegularFile(local)) {
            return local;
        }
        for (URI repository : settings.remoteRepositories()) {
            if (download(repository.resolve(relativePath), local)) {
                return local;
            }
        }
        throw new ResolutionException("not found: " + relativePath + " (searched " + settings.remoteRepositories() + ")");
    }

    /** Downloads into {@code target}; false if the repository does not have the file. */
    private boolean download(URI source, Path target) {
        CompletableFuture<Optional<String>> checksum = CompletableFuture.supplyAsync(() -> checksum(source), executor);
        try {
            Files.createDirectories(target.getParent());
            Path partial = Files.createTempFile(target.getParent(), target.getFileName().toString() + ".", ".part");
            try {
                Optional<String> digest = transfer(source, partial);
                if (digest.isEmpty()) {
                    return false;
                }
                String expected = Parallel.join(checksum)
                        .orElseThrow(() -> new ResolutionException("no SHA-1 checksum published for " + source));
                if (!digest.get().equals(expected)) {
                    throw new ResolutionException("checksum mismatch for " + source + ": expected SHA-1 " + expected
                            + ", downloaded " + digest.get());
                }
                moveIntoPlace(partial, target);
                return true;
            } finally {
                Files.deleteIfExists(partial);
            }
        } catch (IOException e) {
            throw new ResolutionException("cannot download " + source + ": " + e.getMessage(), null, e);
        }
    }

    /** The SHA-1 published at {@code source.sha1}, if any. Checksum files may append the file name. */
    private Optional<String> checksum(URI source) {
        try {
            return open(URI.create(source + ".sha1"), in -> {
                String content = new String(in.readAllBytes(), StandardCharsets.US_ASCII).strip();
                return content.split("\\s+", 2)[0].toLowerCase(Locale.ROOT);
            });
        } catch (IOException e) {
            throw new ResolutionException("cannot download " + source + ".sha1: " + e.getMessage(), null, e);
        }
    }

    /** Copies {@code source} into {@code target} and returns its SHA-1; empty if it does not exist. */
    private Optional<String> transfer(URI source, Path target) throws IOException {
        return open(source, in -> {
            DigestInputStream digest = new DigestInputStream(in, newSha1());
            Files.copy(digest, target, StandardCopyOption.REPLACE_EXISTING);
            return HexFormat.of().formatHex(digest.getMessageDigest().digest());
        });
    }

    /** What reads the content of a resource. */
    private interface Reader<T> {
        T read(InputStream content) throws IOException;
    }

    /** Reads the resource at {@code source}; empty if it does not exist. */
    private <T> Optional<T> open(URI source, Reader<T> reader) throws IOException {
        if ("file".equals(source.getScheme())) {
            Path path = Path.of(source);
            if (!Files.isRegularFile(path)) {
                return Optional.empty();
            }
            try (InputStream in = Files.newInputStream(path)) {
                return Optional.of(reader.read(in));
            }
        }
        Semaphore permits = connections.computeIfAbsent(source.getHost(), host -> new Semaphore(CONNECTIONS_PER_HOST));
        try {
            permits.acquire();
            try {
                HttpRequest request = HttpRequest.newBuilder(source)
                        .timeout(Duration.ofMinutes(2))
                        .header("User-Agent", Compote.NAME)
                        .GET()
                        .build();
                HttpResponse<InputStream> response = http().send(request, HttpResponse.BodyHandlers.ofInputStream());
                try (InputStream body = response.body()) {
                    if (response.statusCode() == 404) {
                        return Optional.empty();
                    }
                    if (response.statusCode() != 200) {
                        throw new ResolutionException("HTTP " + response.statusCode() + " for " + source);
                    }
                    return Optional.of(reader.read(body));
                }
            } finally {
                permits.release();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ResolutionException("interrupted while downloading " + source, null, e);
        }
    }

    private synchronized HttpClient http() {
        if (http == null) {
            http = HttpClient.newBuilder()
                    .executor(executor)
                    .followRedirects(HttpClient.Redirect.NORMAL)
                    .connectTimeout(Duration.ofSeconds(20))
                    .build();
        }
        return http;
    }

    private static void moveIntoPlace(Path partial, Path target) throws IOException {
        try {
            Files.move(partial, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(partial, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static MessageDigest newSha1() {
        try {
            return MessageDigest.getInstance("SHA-1");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-1 is required by every Java platform", e);
        }
    }

    @Override
    public synchronized void close() {
        if (http != null) {
            http.close();
        }
        executor.close();
    }
}
