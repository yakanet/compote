package compote.core.resolve;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import compote.core.TestRepository;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ArtifactStoreTest {

    private static final String JAR = "org/example/lib/1/lib-1.jar";

    @TempDir
    Path dir;

    private TestRepository repository;

    @BeforeEach
    void setUp() {
        repository = new TestRepository(dir.resolve("remote"));
    }

    private ResolutionException fetchFailure() {
        try (ArtifactStore store = new ArtifactStore(repository.settings(dir.resolve("local")))) {
            return assertThrows(ResolutionException.class, () -> store.fetch(JAR));
        }
    }

    @Test
    void downloadsVerifiedFileIntoLocalRepository() throws IOException {
        repository.put(JAR, "content".getBytes(StandardCharsets.UTF_8));

        try (ArtifactStore store = new ArtifactStore(repository.settings(dir.resolve("local")))) {
            Path file = store.fetch(JAR);

            assertEquals(dir.resolve("local").resolve(JAR), file);
            assertEquals("content", Files.readString(file));
        }
        try (Stream<Path> leftovers = Files.list(dir.resolve("local").resolve(JAR).getParent())) {
            assertEquals(1, leftovers.count(), "no temporary file left behind");
        }
    }

    @Test
    void rejectsChecksumMismatchAndKeepsNothing() {
        repository.write(JAR, "tampered".getBytes(StandardCharsets.UTF_8));
        repository.write(JAR + ".sha1", "0000000000000000000000000000000000000000  lib-1.jar".getBytes(StandardCharsets.UTF_8));

        ResolutionException failure = fetchFailure();

        assertTrue(failure.getMessage().startsWith("checksum mismatch for "), failure.getMessage());
        assertFalse(Files.exists(dir.resolve("local").resolve(JAR)));
    }

    @Test
    void rejectsFileWithoutChecksum() {
        repository.write(JAR, "content".getBytes(StandardCharsets.UTF_8));

        assertTrue(fetchFailure().getMessage().startsWith("no SHA-1 checksum published for "));
    }

    @Test
    void reportsMissingFileWithRepositoriesSearched() {

        ResolutionException failure = fetchFailure();

        assertEquals("not found: " + JAR + " (searched " + repository.settings(dir).remoteRepositories() + ")",
                failure.getMessage());
    }
}
