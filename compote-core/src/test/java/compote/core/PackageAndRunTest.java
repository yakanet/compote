package compote.core;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import compote.core.archive.JarWriter;
import compote.core.internal.FileTrees;
import java.io.IOException;
import java.lang.module.ModuleDescriptor;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.jar.JarFile;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PackageAndRunTest {

    private static final String MODULE_INFO = "module demo.app { }\n";

    @TempDir
    Path dir;

    @Test
    void packagesAReproducibleJarThatRunsWithItsResources() throws IOException {
        var project = new TestProject(dir).moduleInfo(MODULE_INFO)
                .file("src/main/java/demo/App.java", """
                        package demo;

                        import java.io.IOException;

                        public class App {
                            public static void main(String[] args) throws IOException {
                                try (var greeting = App.class.getModule().getResourceAsStream("demo/data/greeting.txt")) {
                                    System.out.println(new String(greeting.readAllBytes()).strip());
                                }
                            }
                        }
                        """)
                .file("src/main/resources/demo/data/greeting.txt", "hello from a resource\n")
                .file("src/main/resources/META-INF/notes.txt", "not a package\n");

        var first = packageModule(project.root());
        var bytes = Files.readAllBytes(first.jar());
        FileTrees.deleteRecursively(dir.resolve("build"));
        var second = packageModule(project.root());

        assertEquals(dir.resolve("build/demo.app.jar"), first.jar());
        assertArrayEquals(bytes, Files.readAllBytes(second.jar()), "the jar differs from one build to the next");
        assertEquals("hello from a resource", TestJava.run(List.of(first.jar()), "demo.app"));
        try (var jar = new JarFile(first.jar().toFile())) {
            var names = Collections.list(jar.entries()).stream().map(entry -> entry.getName()).toList();
            assertEquals(List.of("META-INF/", "META-INF/MANIFEST.MF", "demo/", "demo/data/", "META-INF/notes.txt",
                    "demo/App.class", "demo/data/greeting.txt", "module-info.class"), names);
            var time = LocalDateTime.ofInstant(JarWriter.DEFAULT_TIMESTAMP, ZoneOffset.UTC);
            assertTrue(Collections.list(jar.entries()).stream().allMatch(entry -> entry.getTimeLocal().equals(time)));
            assertEquals("demo.App", jar.getManifest().getMainAttributes().getValue("Main-Class"));
            var descriptor = ModuleDescriptor.read(jar.getInputStream(jar.getEntry("module-info.class")));
            assertEquals(Optional.of("demo.App"), descriptor.mainClass());
            assertEquals(Set.of("demo", "demo.data"), descriptor.packages());
        }
    }

    @Test
    void runsTheOnlyMainClassWithTheProgramArguments() {
        var project = new TestProject(dir).moduleInfo(MODULE_INFO)
                .file("src/main/java/demo/Outer.java", """
                        package demo;

                        class Outer {
                            static class Inner {
                                public static void main(String... args) {
                                    System.out.println(String.join("+", args));
                                }
                            }

                            static void main(int notMain) {
                            }
                        }
                        """);
        var build = new ProjectBuild(project.root());

        var compiled = build.compile();

        assertEquals(Optional.of("demo.Outer$Inner"), compiled.mainClass());
        assertEquals("a+b c", TestJava.run(build.runCommand(compiled, List.of("a", "b c")).command()));
    }

    @Test
    void runsTheDeclaredMainClassAmongSeveral() {
        var project = mainClasses("""
                import compote.api.MainClass;

                @MainClass("demo.Second")
                module demo.app {
                    requires static compote.api;
                }
                """);
        var build = new ProjectBuild(project.root());

        assertEquals("second", TestJava.run(build.runCommand(build.compile(), List.of()).command()));
    }

    @Test
    void rejectsADeclaredMainClassWithoutMainMethod() {
        var project = mainClasses("""
                import compote.api.MainClass;

                @MainClass("demo.Missing")
                module demo.app {
                    requires static compote.api;
                }
                """);

        var failure = assertThrows(BuildException.class, () -> new ProjectBuild(project.root()).compile());

        var problem = failure.problems().getFirst();
        assertEquals("@MainClass demo.Missing: demo.app has no class of that name with a public static void"
                + " main(String[]) method", problem.message());
        assertEquals(3, problem.location().line());
    }

    @Test
    void refusesToRunWithoutASingleMainClass() {
        var several = new ProjectBuild(mainClasses(MODULE_INFO).root());
        var none = new ProjectBuild(new TestProject(dir.resolve("none")).moduleInfo(MODULE_INFO)
                .file("src/main/java/demo/Lib.java", "package demo; public class Lib { }\n").root());

        var severalFailure = assertThrows(BuildException.class, () -> several.runCommand(several.compile(), List.of()));
        var noneFailure = assertThrows(BuildException.class, () -> none.runCommand(none.compile(), List.of()));

        assertEquals("several main classes: demo.First, demo.Second; choose one with @MainClass",
                severalFailure.problems().getFirst().message());
        assertEquals("no main class: no class of demo.app has a public static void main(String[]) method",
                noneFailure.problems().getFirst().message());
    }

    @Test
    void refusesAManifestAmongTheResources() {
        var project = new TestProject(dir).moduleInfo(MODULE_INFO)
                .file("src/main/resources/META-INF/MANIFEST.MF", "Manifest-Version: 1.0\n");

        var failure = assertThrows(BuildException.class, () -> packageModule(project.root()));

        var problem = failure.problems().getFirst();
        assertEquals(dir.resolve("src/main/resources/META-INF/MANIFEST.MF"), problem.location().file());
        assertEquals("the build writes the jar's manifest: remove this file", problem.message());
    }

    @Test
    void takesTheJarTimestampFromSourceDateEpoch() {
        assertEquals(JarWriter.DEFAULT_TIMESTAMP, JarWriter.timestamp(Map.of()));
        assertEquals(Instant.parse("2026-01-01T00:00:00Z"), JarWriter.timestamp(Map.of("SOURCE_DATE_EPOCH", "1767225600")));
        var failure = assertThrows(IllegalArgumentException.class, () -> JarWriter.timestamp(Map.of("SOURCE_DATE_EPOCH", "soon")));
        assertEquals("SOURCE_DATE_EPOCH must be a number of seconds, found: soon", failure.getMessage());
    }

    private static PackageResult packageModule(Path root) {
        var build = new ProjectBuild(root);
        return build.packageModule(build.compile());
    }

    private TestProject mainClasses(String moduleInfo) {
        return new TestProject(dir).moduleInfo(moduleInfo)
                .file("src/main/java/demo/First.java", """
                        package demo;

                        public class First {
                            public static void main(String[] args) {
                                System.out.println("first");
                            }
                        }
                        """)
                .file("src/main/java/demo/Second.java", """
                        package demo;

                        public class Second {
                            public static void main(String[] args) {
                                System.out.println("second");
                            }
                        }
                        """);
    }
}
