package compote.core.resolve;

import static compote.core.TestRepository.dependencies;
import static compote.core.TestRepository.dependency;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import compote.core.Problem;
import compote.core.ResolverSettings;
import compote.core.SourceLocation;
import compote.core.TestRepository;
import compote.core.resolve.DependencyResolver.Resolution;
import compote.core.resolve.DependencyResolver.ResolvedArtifact;
import compote.core.resolve.DependencyResolver.Root;
import compote.core.resolve.DependencyResolver.Scope;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class DependencyResolverTest {

    @TempDir
    Path dir;

    private TestRepository repository;

    @BeforeEach
    void setUp() {
        repository = new TestRepository(dir.resolve("remote"));
    }

    private Root root(String coordinates, int line) {
        return new Root(Coordinates.parse(coordinates), new SourceLocation(dir.resolve("module-info.java"), line, 1));
    }

    private static Resolution resolve(ResolverSettings settings, List<Root> roots) {
        try (ArtifactStore store = new ArtifactStore(settings)) {
            return new DependencyResolver(store).resolve(roots);
        }
    }

    private Resolution resolve(ResolverSettings settings, String... roots) {
        return resolve(settings, Arrays.stream(roots).map(coordinates -> root(coordinates, 1)).toList());
    }

    private Resolution resolve(String... roots) {
        return resolve(repository.settings(dir.resolve("local")), roots);
    }

    /** {@code group:artifact:version} to scope, for a resolution without problems. */
    private static Map<String, Scope> resolved(Resolution resolution) {
        assertEquals(List.of(), resolution.problems());
        return resolution.artifacts().stream()
                .collect(Collectors.toMap(artifact -> artifact.coordinates().toString(), ResolvedArtifact::scope));
    }

    @Test
    void followsCompileAndRuntimeDependenciesOnly() {
        repository.library("org.example:lib:1", dependencies(
                dependency("org.example:core:1", ""),
                dependency("org.example:rt:1", "<scope>runtime</scope>"),
                dependency("org.example:tst:1", "<scope>test</scope>"),
                dependency("org.example:prov:1", "<scope>provided</scope>"),
                dependency("org.example:opt:1", "<optional>true</optional>")));
        repository.library("org.example:core:1", dependencies(dependency("org.example:deep:1", "<scope>runtime</scope>")));
        repository.library("org.example:rt:1", dependencies(dependency("org.example:under-rt:1", "")));
        repository.library("org.example:deep:1", "");
        repository.library("org.example:under-rt:1", "");

        Resolution resolution = resolve("org.example:lib:1");

        assertEquals(Map.of(
                "org.example:lib:1", Scope.COMPILE,
                "org.example:core:1", Scope.COMPILE,
                "org.example:deep:1", Scope.RUNTIME,
                "org.example:rt:1", Scope.RUNTIME,
                "org.example:under-rt:1", Scope.RUNTIME), resolved(resolution));
        for (ResolvedArtifact artifact : resolution.artifacts()) {
            assertTrue(Files.isRegularFile(artifact.file()), artifact.toString());
            assertTrue(artifact.file().startsWith(dir.resolve("local")), artifact.toString());
        }
    }

    @Test
    void highestVersionWinsWhateverTheDepth() {
        repository.library("org.example:a:1", dependencies(dependency("org.example:x:1", "")));
        repository.library("org.example:b:1", dependencies(dependency("org.example:c:1", "")));
        repository.library("org.example:c:1", dependencies(dependency("org.example:x:2", "")));
        repository.library("org.example:x:1", "");
        repository.library("org.example:x:2", "");

        assertEquals(Scope.COMPILE, resolved(resolve("org.example:a:1", "org.example:b:1")).get("org.example:x:2"));
    }

    @Test
    void directDeclarationWins() {
        repository.library("org.example:b:1", dependencies(dependency("org.example:x:2", "")));
        repository.library("org.example:x:1", "");
        repository.library("org.example:x:2", "");

        Map<String, Scope> resolved = resolved(resolve("org.example:x:1", "org.example:b:1"));

        assertTrue(resolved.containsKey("org.example:x:1"), resolved.toString());
        assertEquals(2, resolved.size(), resolved.toString());
    }

    @Test
    void higherVersionDropsWhatOnlyTheOlderOneRequired() {
        repository.library("org.example:c:1", dependencies(dependency("org.example:a:1", "")));
        repository.library("org.example:d:1", dependencies(dependency("org.example:e:1", "")));
        repository.library("org.example:e:1", dependencies(dependency("org.example:a:2", "")));
        repository.library("org.example:a:1", dependencies(dependency("org.example:gone:1", "")));
        repository.library("org.example:a:2", "");
        repository.library("org.example:gone:1", "");

        Map<String, Scope> resolved = resolved(resolve("org.example:c:1", "org.example:d:1"));

        assertEquals(List.of("org.example:a:2", "org.example:c:1", "org.example:d:1", "org.example:e:1"),
                resolved.keySet().stream().sorted().toList());
    }

    @Test
    void exclusionsApplyBelowTheDependencyDeclaringThem() {
        String excludeCore = "<exclusions><exclusion><groupId>org.example</groupId><artifactId>core</artifactId>"
                + "</exclusion></exclusions>";
        String excludeAll = "<exclusions><exclusion><groupId>*</groupId><artifactId>*</artifactId></exclusion></exclusions>";
        repository.library("org.example:lib:1", dependencies(
                dependency("org.example:mid:1", excludeCore),
                dependency("org.example:other:1", excludeAll)));
        repository.library("org.example:mid:1", dependencies(dependency("org.example:core:1", "")));
        repository.library("org.example:other:1", dependencies(dependency("org.example:dropped:1", "")));
        repository.library("org.example:core:1", "");
        repository.library("org.example:dropped:1", "");

        assertEquals(List.of("org.example:lib:1", "org.example:mid:1", "org.example:other:1"),
                resolved(resolve("org.example:lib:1")).keySet().stream().sorted().toList());
    }

    @Test
    void reportsMissingDeclaredDependencyAtItsDeclaration() {
        Problem problem = resolve(repository.settings(dir.resolve("local")), List.of(root("org.example:nope:1.0", 3)))
                .problems().getFirst();

        assertEquals(3, problem.location().line());
        assertTrue(problem.location().file().endsWith("module-info.java"));
        assertTrue(problem.message().startsWith("cannot resolve org.example:nope:1.0: not found"), problem.message());
    }

    @Test
    void reportsMissingTransitiveDependencyWithItsChain() {
        repository.library("org.example:lib:1", dependencies(dependency("org.example:mid:1", "")));
        repository.library("org.example:mid:1", dependencies(dependency("org.example:missing:1", "")));

        Problem problem = resolve("org.example:lib:1").problems().getFirst();

        assertTrue(problem.message().startsWith("cannot resolve org.example:missing:1: not found"), problem.message());
        assertTrue(problem.message().endsWith("(required by org.example:mid:1 <- org.example:lib:1)"), problem.message());
    }

    @Test
    void reportsDuplicateDeclarationsAndUnsupportedVersions() {
        repository.library("org.example:lib:1", "");

        List<String> messages = resolve("org.example:lib:1", "org.example:lib:2", "org.example:snap:1.0-SNAPSHOT")
                .problems().stream().map(Problem::message).toList();

        assertEquals(List.of("org.example:lib is declared twice", "SNAPSHOT versions are not supported: 1.0-SNAPSHOT"),
                messages);
    }

    @Test
    void resolvesFromTheLocalRepositoryWithoutRemote() {
        repository.library("org.example:lib:1", dependencies(dependency("org.example:core:1", "")));
        repository.library("org.example:core:1", "");
        resolved(resolve("org.example:lib:1"));

        Resolution offline = resolve(new ResolverSettings(dir.resolve("local"), List.of()), "org.example:lib:1");

        assertEquals(2, resolved(offline).size());
    }
}
