package compote.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Compiles real small projects in a temporary directory. */
class ProjectBuildTest {

    private static final String MAIN = """
            package demo;

            public class Main {
                public static void main(String[] args) {
                    System.out.println("hello from " + Main.class.getModule().getName());
                }
            }
            """;

    @TempDir
    Path dir;

    @Test
    void compilesModuleWithoutDependencies() {
        TestProject project = new TestProject(dir)
                .moduleInfo("""
                        module demo.app {
                        }
                        """)
                .file("src/main/java/demo/Main.java", MAIN);

        CompileResult result = new ProjectBuild(project.root()).compile();

        assertEquals("demo.app", result.moduleName());
        assertEquals(2, result.sourceCount());
        assertEquals(dir.resolve("build/classes"), result.classes());
        assertTrue(Files.isRegularFile(result.classes().resolve("module-info.class")));
        assertTrue(Files.isRegularFile(result.classes().resolve("demo/Main.class")));
        assertEquals("hello from demo.app", TestJava.run(List.of(result.classes()), "demo.app/demo.Main"));
    }

    @Test
    void runsModuleThatRequiresCompoteApiAtRuntime() {
        TestProject project = new TestProject(dir)
                .moduleInfo("""
                        module demo.app {
                            requires compote.api;
                        }
                        """)
                .file("src/main/java/demo/Main.java", """
                        package demo;

                        public class Main {
                            public static void main(String[] args) {
                                System.out.println(compote.api.Dependency.class.getSimpleName());
                            }
                        }
                        """);

        CompileResult result = new ProjectBuild(project.root()).compile();

        assertEquals("Dependency", TestJava.run(result.runtimeModulePath(), "demo.app/demo.Main"));
    }

    @Test
    void removesStaleClassesBeforeCompiling() {
        TestProject project = new TestProject(dir)
                .moduleInfo("module demo.app { }\n")
                .file("src/main/java/demo/Main.java", MAIN)
                .file("build/classes/demo/Stale.class", "stale");

        new ProjectBuild(project.root()).compile();

        assertFalse(Files.exists(dir.resolve("build/classes/demo/Stale.class")));
    }

    @Test
    void reportsMissingModuleInfo() {
        TestProject project = new TestProject(dir).file("src/main/java/demo/Main.java", MAIN);

        BuildException failure = assertThrows(BuildException.class, () -> new ProjectBuild(project.root()).compile());

        Problem problem = failure.problems().getFirst();
        assertEquals(dir.resolve("src/main/java/module-info.java"), problem.location().file());
        assertTrue(problem.message().contains("module descriptor not found"));
    }

    @Test
    void reportsNonLiteralDependency() {
        TestProject project = new TestProject(dir).moduleInfo("""
                import compote.api.Dependency;

                @Dependency("com.google.guava:guava:" + Versions.GUAVA)
                module demo.app {
                    requires static compote.api;
                }
                """);

        BuildException failure = assertThrows(BuildException.class, () -> new ProjectBuild(project.root()).compile());

        Problem problem = failure.problems().getFirst();
        assertEquals(3, problem.location().line());
        assertTrue(problem.message().contains("single string literal"), problem.message());
    }

    @Test
    void reportsSyntaxErrorInModuleInfo() {
        TestProject project = new TestProject(dir).moduleInfo("""
                module demo.app {
                    requires
                }
                """);

        BuildException failure = assertThrows(BuildException.class, () -> new ProjectBuild(project.root()).compile());

        Problem problem = failure.problems().getFirst();
        assertEquals(dir.resolve("src/main/java/module-info.java"), problem.location().file());
        assertEquals(2, problem.location().line());
    }

    @Test
    void reportsSyntaxErrorInSource() {
        TestProject project = new TestProject(dir)
                .moduleInfo("module demo.app { }\n")
                .file("src/main/java/demo/Main.java", """
                        package demo;

                        public class Main {
                            int x = 1
                        }
                        """);

        BuildException failure = assertThrows(BuildException.class, () -> new ProjectBuild(project.root()).compile());

        Problem problem = failure.problems().getFirst();
        assertEquals(dir.resolve("src/main/java/demo/Main.java"), problem.location().file());
        assertEquals(4, problem.location().line());
        assertEquals("src/main/java/demo/Main.java:4: error: ';' expected", problem.format(dir));
    }

    @Test
    void reportsTypeErrorInSource() {
        TestProject project = new TestProject(dir)
                .moduleInfo("module demo.app { }\n")
                .file("src/main/java/demo/Main.java", """
                        package demo;

                        public class Main {
                            Missing field;
                        }
                        """);

        BuildException failure = assertThrows(BuildException.class, () -> new ProjectBuild(project.root()).compile());

        Problem problem = failure.problems().getFirst();
        assertEquals(4, problem.location().line());
        assertTrue(problem.message().startsWith("cannot find symbol"), problem.message());
    }
}
