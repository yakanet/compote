package compote.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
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
    void compilesModuleWithoutDependencies() throws Exception {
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
        assertEquals("hello from demo.app", run(result.classes(), "demo.app/demo.Main"));
    }

    @Test
    void compileTimeApiIsVisibleAndNotNeededAtRuntime() throws Exception {
        TestProject project = new TestProject(dir)
                .moduleInfo("""
                        import compote.api.Dependency;

                        @Dependency("com.example:lib:1.0")
                        module demo.app {
                            requires static compote.api;
                        }
                        """)
                .file("src/main/java/demo/Main.java", MAIN);

        CompileResult result = new ProjectBuild(project.root()).compile();

        assertEquals("hello from demo.app", run(result.classes(), "demo.app/demo.Main"));
        Problem warning = result.problems().getFirst();
        assertFalse(warning.isError());
        assertEquals(3, warning.location().line());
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

    /** Runs a compiled module in a separate JVM, with nothing but its classes on the module path. */
    private static String run(Path modulePath, String mainModuleAndClass) throws IOException, InterruptedException {
        Path java = Path.of(System.getProperty("java.home"), "bin", "java");
        Process process = new ProcessBuilder(
                List.of(java.toString(), "--module-path", modulePath.toString(), "-m", mainModuleAndClass))
                .redirectErrorStream(true)
                .start();
        String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        assertTrue(process.waitFor(30, TimeUnit.SECONDS), "process timed out");
        assertEquals(0, process.exitValue(), output);
        return output.lines()
                .filter(line -> !line.startsWith("Picked up JAVA_TOOL_OPTIONS"))
                .collect(Collectors.joining());
    }
}
