package compote.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Projects with dependencies, resolved from a repository on disk. */
class ProjectDependenciesTest {

    private static final String MAIN = """
            package demo;

            public class Main {
                public static void main(String[] args) {
                    System.out.println(demo.lib.Greeter.greet("compote"));
                }
            }
            """;

    @TempDir
    Path dir;

    private TestRepository repository;
    private TestProject project;

    @BeforeEach
    void setUp() {
        repository = new TestRepository(dir.resolve("remote"));
        byte[] library = TestJava.moduleJar(dir.resolve("lib-build"), Map.of(
                "module-info.java", "module demo.lib { exports demo.lib; }",
                "demo/lib/Greeter.java", """
                        package demo.lib;

                        public class Greeter {
                            public static String greet(String name) {
                                return "hello " + name;
                            }
                        }
                        """));
        repository.pom("org.example:demo-lib:1.0", "").jar("org.example:demo-lib:1.0", library);
        project = new TestProject(dir.resolve("app"));
    }

    private ProjectBuild build() {
        return new ProjectBuild(project.root(), repository.settings(dir.resolve("local")));
    }

    private Problem firstProblem() {
        return assertThrows(BuildException.class, () -> build().compile()).problems().getFirst();
    }

    @Test
    void compilesAndRunsAgainstResolvedLibrary() {
        project.moduleInfo("""
                        import compote.api.Dependency;

                        @Dependency("org.example:demo-lib:1.0")
                        module demo.app {
                            requires static compote.api;
                            requires demo.lib;
                        }
                        """)
                .file("src/main/java/demo/Main.java", MAIN);

        CompileResult result = build().compile();

        assertEquals(1, result.dependencyCount());
        assertEquals(List.of(), result.problems());
        assertEquals("hello compote", TestJava.run(result.runtimeModulePath(), "demo.app/demo.Main"));
    }

    @Test
    void reportsDependencyNotFoundAtItsDeclaration() {
        project.moduleInfo("""
                import compote.api.Dependency;

                @Dependency("org.example:nope:1.0")
                module demo.app {
                    requires static compote.api;
                }
                """);

        Problem problem = firstProblem();

        assertEquals(project.moduleInfoPath(), problem.location().file());
        assertEquals(3, problem.location().line());
        assertTrue(problem.message().startsWith("cannot resolve org.example:nope:1.0: not found"), problem.message());
    }

    @Test
    void reportsRequiredModuleThatNoDependencyProvides() {
        project.moduleInfo("""
                module demo.app {
                    requires demo.lib;
                }
                """);

        Problem problem = firstProblem();

        assertEquals(2, problem.location().line());
        assertTrue(problem.message().startsWith("module demo.lib not found: no declared dependency provides it"),
                problem.message());
    }

    @Test
    void warnsAboutDependencyThatIsNotRequired() {
        project.moduleInfo("""
                import compote.api.Dependency;

                @Dependency("org.example:demo-lib:1.0")
                module demo.app {
                    requires static compote.api;
                }
                """);

        CompileResult result = build().compile();

        Problem warning = result.problems().getFirst();
        assertFalse(warning.isError());
        assertEquals(3, warning.location().line());
        assertEquals("org.example:demo-lib:1.0 provides module demo.lib, which module-info.java does not require",
                warning.message());
    }

    @Test
    void reportsTwoDependenciesProvidingTheSameModule() {
        repository.pom("org.example:demo-lib-copy:1.0", "")
                .jar("org.example:demo-lib-copy:1.0", TestJava.moduleJar(dir.resolve("copy-build"), Map.of(
                        "module-info.java", "module demo.lib { }")));
        project.moduleInfo("""
                import compote.api.Dependency;

                @Dependency("org.example:demo-lib:1.0")
                @Dependency("org.example:demo-lib-copy:1.0")
                module demo.app {
                    requires static compote.api;
                    requires demo.lib;
                }
                """);

        Problem problem = firstProblem();

        assertEquals(4, problem.location().line());
        assertEquals("module demo.lib is provided by both org.example:demo-lib:1.0 and org.example:demo-lib-copy:1.0",
                problem.message());
    }

    @Test
    void reportsMalformedCoordinates() {
        project.moduleInfo("""
                import compote.api.Dependency;

                @Dependency("guava")
                module demo.app {
                    requires static compote.api;
                }
                """);

        Problem problem = firstProblem();

        assertEquals(3, problem.location().line());
        assertEquals("expected group:artifact:version, found: guava", problem.message());
    }
}
