package compote.core;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.file.Path;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Resolves Guava and its transitive dependencies from Maven Central into the real local
 * repository, as a user's build would, then compiles and runs a program using it.
 */
@Tag("network")
class GuavaFromMavenCentralTest {

    @TempDir
    Path dir;

    @Test
    void compilesAndRunsWithGuava() {
        TestProject project = new TestProject(dir)
                .moduleInfo("""
                        import compote.api.Dependency;

                        @Dependency("com.google.guava:guava:33.0.0-jre")
                        module demo.app {
                            requires static compote.api;
                            requires com.google.common;
                        }
                        """)
                .file("src/main/java/demo/Main.java", """
                        package demo;

                        import com.google.common.collect.ImmutableList;

                        public class Main {
                            public static void main(String[] args) {
                                System.out.println(ImmutableList.of("a", "b").reverse());
                            }
                        }
                        """);

        CompileResult result = new ProjectBuild(project.root()).compile();

        assertEquals(7, result.dependencyCount());
        assertEquals("[b, a]", TestJava.run(result.runtimeModulePath(), "demo.app/demo.Main"));
    }
}
