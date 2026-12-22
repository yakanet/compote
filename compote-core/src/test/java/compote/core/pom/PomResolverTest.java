package compote.core.pom;

import static compote.core.TestRepository.dependencies;
import static compote.core.TestRepository.dependency;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import compote.core.TestRepository;
import compote.core.config.Coordinates;
import compote.core.repository.ArtifactStore;
import compote.core.repository.ResolutionException;
import java.nio.file.Path;
import java.util.Map;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PomResolverTest {

    @TempDir
    Path dir;

    private TestRepository repository;
    private ArtifactStore store;
    private PomResolver poms;

    @BeforeEach
    void setUp() {
        repository = new TestRepository(dir.resolve("remote"));
        store = new ArtifactStore(repository.settings(dir.resolve("local")));
        poms = new PomResolver(store);
    }

    @AfterEach
    void tearDown() {
        store.close();
    }

    private EffectivePom effective(String coordinates) {
        return poms.effective(Coordinates.parse(coordinates));
    }

    /** {@code group:artifact} to {@code version scope} of each dependency. */
    private static Map<String, String> summary(EffectivePom pom) {
        return pom.dependencies().stream().collect(Collectors.toMap(
                dependency -> dependency.id().toString(),
                dependency -> dependency.version() + " " + dependency.scope()));
    }

    private ResolutionException failure(String coordinates) {
        return assertThrows(ResolutionException.class, () -> effective(coordinates));
    }

    @Test
    void inheritsCoordinatesPropertiesAndManagementFromParents() {
        repository.pom("org.example:grandparent:1", """
                <packaging>pom</packaging>
                <properties><lib.version>1.0</lib.version></properties>
                """);
        repository.rawPom("org.example:parent:1", """
                <project>
                  <parent><groupId>org.example</groupId><artifactId>grandparent</artifactId><version>1</version></parent>
                  <artifactId>parent</artifactId>
                  <packaging>pom</packaging>
                  <properties><lib.version>2.0</lib.version></properties>
                  <dependencyManagement><dependencies>
                    <dependency><groupId>org.example</groupId><artifactId>lib</artifactId><version>${lib.version}</version><scope>runtime</scope></dependency>
                  </dependencies></dependencyManagement>
                </project>
                """);
        repository.rawPom("org.example:child:1", """
                <project>
                  <parent><groupId>org.example</groupId><artifactId>parent</artifactId><version>1</version></parent>
                  <artifactId>child</artifactId>
                  <properties><lib.version>2.1</lib.version></properties>
                  <dependencies>
                    <dependency><groupId>org.example</groupId><artifactId>lib</artifactId></dependency>
                    <dependency><groupId>${project.groupId}</groupId><artifactId>sibling</artifactId><version>${project.version}</version></dependency>
                  </dependencies>
                </project>
                """);

        var pom = effective("org.example:child:1");

        assertEquals(Coordinates.parse("org.example:child:1"), pom.coordinates());
        assertEquals(Map.of("org.example:lib", "2.1 runtime", "org.example:sibling", "1 compile"), summary(pom));
    }

    @Test
    void importsBomsWithExplicitManagementFirstThenFirstImportWins() {
        repository.pom("org.example:bom-one:1", """
                <packaging>pom</packaging>
                <dependencyManagement>%s</dependencyManagement>
                """.formatted(dependencies(dependency("org.example:a:1", ""), dependency("org.example:b:1", ""))));
        repository.pom("org.example:bom-two:1", """
                <packaging>pom</packaging>
                <dependencyManagement>%s</dependencyManagement>
                """.formatted(dependencies(dependency("org.example:b:2", ""), dependency("org.example:c:2", ""))));
        var bomImport = "<type>pom</type><scope>import</scope>";
        repository.pom("org.example:app:1", """
                <dependencyManagement>%s</dependencyManagement>
                %s""".formatted(
                dependencies(
                        dependency("org.example:bom-one:1", bomImport),
                        dependency("org.example:a:9", ""),
                        dependency("org.example:bom-two:1", bomImport)),
                dependencies(dependency("org.example:a", ""), dependency("org.example:b", ""),
                        dependency("org.example:c", ""))));

        assertEquals(Map.of("org.example:a", "9 compile", "org.example:b", "1 compile", "org.example:c", "2 compile"),
                summary(effective("org.example:app:1")));
    }

    @Test
    void appliesProfilesDeterministically() {
        repository.pom("org.example:by-default:1", """
                <profiles>
                  <profile><id>p</id><activation><activeByDefault>true</activeByDefault></activation>%s</profile>
                </profiles>
                """.formatted(dependencies(dependency("org.example:x:1", ""))));
        repository.pom("org.example:jdk-wins:1", """
                <profiles>
                  <profile><id>default</id><activation><activeByDefault>true</activeByDefault></activation>%s</profile>
                  <profile><id>modern</id><activation><jdk>[11,)</jdk></activation>%s</profile>
                  <profile><id>legacy</id><activation><jdk>1.8</jdk></activation>%s</profile>
                  <profile><id>unless</id><activation><property><name>!skip</name></property></activation>%s</profile>
                  <profile><id>windows</id><activation><os><family>windows</family></os></activation>%s</profile>
                </profiles>
                """.formatted(
                dependencies(dependency("org.example:x:1", "")),
                dependencies(dependency("org.example:y:1", "")),
                dependencies(dependency("org.example:z:1", "")),
                dependencies(dependency("org.example:w:1", "")),
                dependencies(dependency("org.example:v:1", ""))));

        assertEquals(Map.of("org.example:x", "1 compile"), summary(effective("org.example:by-default:1")));
        assertEquals(Map.of("org.example:y", "1 compile", "org.example:w", "1 compile"),
                summary(effective("org.example:jdk-wins:1")));
    }

    @Test
    void leavesAnUnresolvedPropertyNothingReadsAsMavenDoes() {
        repository.rawPom("org.example:bom:1", """
                <project>
                  <groupId>org.example</groupId><artifactId>bom</artifactId><version>1</version>
                  <packaging>pom</packaging>
                  <dependencyManagement><dependencies>
                    <dependency><groupId>org.apache.maven</groupId><artifactId>maven-compat</artifactId><version>${maven.version}</version></dependency>
                    <dependency><groupId>org.example</groupId><artifactId>lib</artifactId><version>${maven.version}</version></dependency>
                  </dependencies></dependencyManagement>
                </project>
                """);
        repository.rawPom("org.example:app:1", """
                <project>
                  <groupId>org.example</groupId><artifactId>app</artifactId><version>1</version>
                  <dependencyManagement><dependencies>
                    <dependency><groupId>org.example</groupId><artifactId>bom</artifactId><version>1</version><type>pom</type><scope>import</scope></dependency>
                  </dependencies></dependencyManagement>
                  <dependencies>
                    <dependency><groupId>org.example</groupId><artifactId>tool</artifactId><version>${tool.version}</version><scope>test</scope></dependency>
                    <dependency><groupId>org.example</groupId><artifactId>lib</artifactId></dependency>
                  </dependencies>
                </project>
                """);
        repository.rawPom("org.example:quiet:1", """
                <project>
                  <groupId>org.example</groupId><artifactId>quiet</artifactId><version>1</version>
                  <dependencyManagement><dependencies>
                    <dependency><groupId>org.example</groupId><artifactId>bom</artifactId><version>1</version><type>pom</type><scope>import</scope></dependency>
                  </dependencies></dependencyManagement>
                  <dependencies>
                    <dependency><groupId>org.example</groupId><artifactId>tool</artifactId><version>${tool.version}</version><scope>test</scope></dependency>
                  </dependencies>
                </project>
                """);

        var failure = failure("org.example:app:1");

        assertEquals(Map.of("org.example:tool", "${tool.version} test"), summary(effective("org.example:quiet:1")));
        assertEquals("unresolved property ${maven.version}", failure.getMessage());
        assertTrue(failure.location().file().endsWith("bom-1.pom"), failure.location().toString());
        assertEquals(6, failure.location().line());
    }

    @Test
    void reportsUnresolvedPropertyAtItsLine() {
        repository.pom("org.example:app:1", dependencies(
                "\n" + dependency("org.example:lib:${missing.version}", "") + "\n"));

        var failure = failure("org.example:app:1");

        assertEquals("unresolved property ${missing.version}", failure.getMessage());
        assertTrue(failure.location().file().endsWith("app-1.pom"), failure.location().toString());
        assertEquals(8, failure.location().line());
    }

    @Test
    void reportsWhatItDoesNotHandle() {
        repository.pom("org.example:range:1", dependencies(dependency("org.example:lib:[1.0,2.0)", "")));
        repository.pom("org.example:unversioned:1", dependencies(dependency("org.example:lib", "")));
        repository.pom("org.example:moved:1", """
                <distributionManagement><relocation><groupId>org.other</groupId></relocation></distributionManagement>
                """);

        assertEquals("version ranges are not supported: [1.0,2.0)", failure("org.example:range:1").getMessage());
        assertTrue(failure("org.example:unversioned:1").getMessage().startsWith("no version for org.example:lib"));
        assertTrue(failure("org.example:moved:1").getMessage().contains("relocated to org.other:"));
        assertTrue(failure("org.example:absent:1").getMessage().startsWith("not found: org/example/absent/1/absent-1.pom"));
    }

    @Test
    void mapsTypesToClassifiersAndExtensions() {
        repository.pom("org.example:app:1", dependencies(
                dependency("org.example:lib:1", "<type>test-jar</type><scope>test</scope>"),
                dependency("org.example:natives:1", "<classifier>linux</classifier>")));

        var dependencies = effective("org.example:app:1").dependencies();

        assertEquals("tests", dependencies.get(0).id().classifier());
        assertEquals("jar", dependencies.get(0).extension());
        assertEquals("linux", dependencies.get(1).id().classifier());
    }
}
