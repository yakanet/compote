package compote.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Projects of several modules, built in the order of their requires. */
class MultiModuleTest {

    @TempDir
    Path dir;

    private TestRepository repository;

    @BeforeEach
    void setUp() {
        repository = new TestRepository(dir.resolve("remote"));
        for (var version : List.of("1.0", "2.0")) {
            repository.pom("org.example:words:" + version, "").jar("org.example:words:" + version,
                    TestJava.moduleJar(dir.resolve("words-" + version), Map.of(
                            "module-info.java", "module demo.words { exports demo.words; }",
                            "demo/words/Words.java", """
                                    package demo.words;

                                    public class Words {
                                        public static String hello() {
                                            return "hello %s";
                                        }
                                    }
                                    """.formatted(version))));
        }
    }

    private ProjectBuild build(Path root) {
        return new ProjectBuild(root, repository.settings(dir.resolve("local")));
    }

    @Test
    void buildsEachModuleAfterTheModulesItRequiresAndRunsWithTheirDependencies() {
        var project = appAndLib();
        var build = build(project.root());

        var compiled = build.compileAll();

        assertEquals(List.of("demo.lib", "demo.app"), compiled.stream().map(CompileResult::moduleName).toList());
        var app = build.moduleToRun(compiled, null);
        assertEquals("demo.app", app.moduleName());
        assertEquals("hello 1.0 from lib", TestJava.run(build.runCommand(app, List.of()).command()));
    }

    @Test
    void distributesAModuleWithTheModulesItRequiresAndTheirDependencies() throws IOException {
        var project = appAndLib();
        var build = build(project.root());
        var compiled = build.compileAll();

        var dist = build.distribute(compiled, build.moduleToRun(compiled, null));

        assertEquals(project.root().resolve("app/build/dist"), dist);
        try (var jars = Files.list(dist.resolve("lib"))) {
            assertEquals(List.of("demo.app.jar", "demo.lib.jar", "words-1.0.jar"),
                    jars.map(jar -> jar.getFileName().toString()).sorted().toList());
        }
        assertEquals("hello 1.0 from lib", TestJava.run(List.of("sh", dist.resolve("bin/demo.app").toString())));
    }

    private TestProject appAndLib() {
        return new TestProject(dir.resolve("project"))
                .file("app/src/main/java/module-info.java", "module demo.app { requires demo.lib; }\n")
                .file("app/src/main/java/demo/app/Main.java", """
                        package demo.app;

                        public class Main {
                            public static void main(String[] args) {
                                System.out.println(demo.lib.Greeter.greet());
                            }
                        }
                        """)
                .file("lib/src/main/java/module-info.java", """
                        import compote.api.Dependency;

                        @Dependency("org.example:words:1.0")
                        module demo.lib {
                            requires static compote.api;
                            requires transitive demo.words;
                            exports demo.lib;
                        }
                        """)
                .file("lib/src/main/java/demo/lib/Greeter.java", """
                        package demo.lib;

                        public class Greeter {
                            public static String greet() {
                                return demo.words.Words.hello() + " from lib";
                            }
                        }
                        """)
                .file("examples/other/src/main/java/module-info.java", "module not.built { }\n");
    }

    @Test
    void reportsACycleWithEveryRequiresInIt() {
        var project = new TestProject(dir.resolve("project"))
                .file("a/src/main/java/module-info.java", "module demo.a {\n    requires demo.b;\n}\n")
                .file("b/src/main/java/module-info.java", "module demo.b {\n    requires demo.c;\n}\n")
                .file("c/src/main/java/module-info.java", "module demo.c {\n    requires demo.a;\n}\n");

        var failure = assertThrows(BuildException.class, () -> build(project.root()).compileAll());

        assertEquals(List.of("cycle between modules: demo.a -> demo.b -> demo.c -> demo.a"),
                failure.problems().stream().map(Problem::message).distinct().toList());
        assertEquals(List.of(project.root().resolve("a/src/main/java/module-info.java"),
                        project.root().resolve("b/src/main/java/module-info.java"),
                        project.root().resolve("c/src/main/java/module-info.java")),
                failure.problems().stream().map(problem -> problem.location().file()).toList());
        assertTrue(failure.problems().stream().allMatch(problem -> problem.location().line() == 2));
    }

    @Test
    void rejectsTwoModulesOfTheSameName() {
        var project = new TestProject(dir.resolve("project"))
                .file("one/src/main/java/module-info.java", "module demo.same { }\n")
                .file("two/src/main/java/module-info.java", "module demo.same { }\n");

        var failure = assertThrows(BuildException.class, () -> build(project.root()).compileAll());

        assertEquals("module demo.same is also declared in " + project.root().resolve("one/src/main/java/module-info.java"),
                failure.problems().getFirst().message());
    }

    @Test
    void prefersAProjectModuleToTheModuleOfTheSameNameShippedWithCompote() {
        var project = new TestProject(dir.resolve("project"))
                .file("api/src/main/java/module-info.java", "module compote.api { exports compote.api; }\n")
                .file("api/src/main/java/compote/api/OnlyInTheProject.java",
                        "package compote.api; public class OnlyInTheProject { }\n")
                .file("app/src/main/java/module-info.java", "module demo.app { requires compote.api; }\n")
                .file("app/src/main/java/demo/App.java",
                        "package demo; public class App { Object marker = new compote.api.OnlyInTheProject(); }\n");

        var compiled = build(project.root()).compileAll();

        assertEquals(List.of("compote.api", "demo.app"), compiled.stream().map(CompileResult::moduleName).toList());
    }

    @Test
    void resolvesTheLibrariesOfRequiredModulesWithTheModuleOwnVersionWinning() {
        var project = new TestProject(dir.resolve("project"))
                .file("app/src/main/java/module-info.java", """
                        import compote.api.Dependency;

                        @Dependency("org.example:words:2.0")
                        module demo.app {
                            requires static compote.api;
                            requires demo.lib;
                        }
                        """)
                .file("app/src/main/java/demo/app/Main.java", """
                        package demo.app;

                        public class Main {
                            public static void main(String[] args) {
                                System.out.println(demo.lib.Greeter.greet());
                            }
                        }
                        """)
                .file("lib/src/main/java/module-info.java", """
                        import compote.api.Dependency;

                        @Dependency("org.example:words:1.0")
                        module demo.lib {
                            requires static compote.api;
                            requires demo.words;
                            exports demo.lib;
                        }
                        """)
                .file("lib/src/main/java/demo/lib/Greeter.java", """
                        package demo.lib;

                        public class Greeter {
                            public static String greet() {
                                return demo.words.Words.hello();
                            }
                        }
                        """);
        var build = build(project.root());

        var compiled = build.compileAll();

        var app = compiled.getLast();
        assertEquals(List.of("org.example:words:2.0 provides module demo.words, which module-info.java does not require"),
                app.problems().stream().map(Problem::message).toList());
        assertEquals("hello 2.0", TestJava.run(build.runCommand(app, List.of()).command()));
    }
}
