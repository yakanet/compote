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
        var project = new TestProject(dir)
                .moduleInfo("""
                        module demo.app {
                        }
                        """)
                .file("src/main/java/demo/Main.java", MAIN);

        var result = new ProjectBuild(project.root()).compile();

        assertEquals("demo.app", result.moduleName());
        assertEquals(2, result.sourceCount());
        assertEquals(dir.resolve("build/classes"), result.classes());
        assertTrue(Files.isRegularFile(result.classes().resolve("module-info.class")));
        assertTrue(Files.isRegularFile(result.classes().resolve("demo/Main.class")));
        assertEquals("hello from demo.app", TestJava.run(List.of(result.classes()), "demo.app/demo.Main"));
    }

    @Test
    void runsModuleThatRequiresCompoteApiAtRuntime() {
        var project = new TestProject(dir)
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

        var result = new ProjectBuild(project.root()).compile();

        assertEquals("Dependency", TestJava.run(result.runtimeModulePath(), "demo.app/demo.Main"));
    }

    @Test
    void removesStaleClassesBeforeCompiling() {
        var project = new TestProject(dir)
                .moduleInfo("module demo.app { }\n")
                .file("src/main/java/demo/Main.java", MAIN)
                .file("build/classes/demo/Stale.class", "stale");

        new ProjectBuild(project.root()).compile();

        assertFalse(Files.exists(dir.resolve("build/classes/demo/Stale.class")));
    }

    @Test
    void reportsMissingModuleInfo() {
        var project = new TestProject(dir).file("src/main/java/demo/Main.java", MAIN);

        var failure = assertThrows(BuildException.class, () -> new ProjectBuild(project.root()).compile());

        var problem = failure.problems().getFirst();
        assertEquals(dir.resolve("src/main/java/module-info.java"), problem.location().file());
        assertTrue(problem.message().contains("module descriptor not found"));
    }

    @Test
    void namesTheModulesOfADirectoryThatIsNotOne() {
        var project = new TestProject(dir)
                .file("app/src/main/java/module-info.java", "module demo.app { }\n")
                .file("lib/src/main/java/module-info.java", "module demo.lib { }\n")
                .file("lib/nested/src/main/java/module-info.java", "module demo.nested { }\n")
                .file("build/copy/src/main/java/module-info.java", "module demo.copy { }\n")
                .file(".hidden/src/main/java/module-info.java", "module demo.hidden { }\n");

        var failure = assertThrows(BuildException.class, () -> new ProjectBuild(project.root()).compile());

        var problem = failure.problems().getFirst();
        assertEquals(dir.resolve("src/main/java/module-info.java"), problem.location().file());
        assertTrue(problem.message().startsWith("not a module: this directory holds the modules app, lib;"), problem.message());
    }

    @Test
    void reportsNonLiteralDependency() {
        var project = new TestProject(dir).moduleInfo("""
                import compote.api.Dependency;

                @Dependency("com.google.guava:guava:" + Versions.GUAVA)
                module demo.app {
                    requires static compote.api;
                }
                """);

        var failure = assertThrows(BuildException.class, () -> new ProjectBuild(project.root()).compile());

        var problem = failure.problems().getFirst();
        assertEquals(3, problem.location().line());
        assertTrue(problem.message().contains("single string literal"), problem.message());
    }

    @Test
    void reportsSyntaxErrorInModuleInfo() {
        var project = new TestProject(dir).moduleInfo("""
                module demo.app {
                    requires
                }
                """);

        var failure = assertThrows(BuildException.class, () -> new ProjectBuild(project.root()).compile());

        var problem = failure.problems().getFirst();
        assertEquals(dir.resolve("src/main/java/module-info.java"), problem.location().file());
        assertEquals(2, problem.location().line());
    }

    @Test
    void reportsSyntaxErrorInSource() {
        var project = new TestProject(dir)
                .moduleInfo("module demo.app { }\n")
                .file("src/main/java/demo/Main.java", """
                        package demo;

                        public class Main {
                            int x = 1
                        }
                        """);

        var failure = assertThrows(BuildException.class, () -> new ProjectBuild(project.root()).compile());

        var problem = failure.problems().getFirst();
        assertEquals(dir.resolve("src/main/java/demo/Main.java"), problem.location().file());
        assertEquals(4, problem.location().line());
        assertEquals("src/main/java/demo/Main.java:4: error: ';' expected", problem.format(dir));
    }

    @Test
    void reportsTypeErrorInSource() {
        var project = new TestProject(dir)
                .moduleInfo("module demo.app { }\n")
                .file("src/main/java/demo/Main.java", """
                        package demo;

                        public class Main {
                            Missing field;
                        }
                        """);

        var failure = assertThrows(BuildException.class, () -> new ProjectBuild(project.root()).compile());

        var problem = failure.problems().getFirst();
        assertEquals(4, problem.location().line());
        assertTrue(problem.message().startsWith("cannot find symbol"), problem.message());
    }
}
