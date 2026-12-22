package compote.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import compote.core.ProjectModel.Library;
import compote.core.ProjectModel.Use;
import compote.core.compile.ShippedModule;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The project as an IDE sees it: found without compiling, from module-info files and resolution. */
class ProjectModelTest {

    @TempDir
    Path dir;

    private TestRepository repository;

    @BeforeEach
    void setUp() {
        repository = new TestRepository(dir.resolve("remote"));
        repository.pom("org.example:words:1.0", "").jar("org.example:words:1.0",
                TestJava.moduleJar(dir.resolve("words"), Map.of("module-info.java", "module demo.words { }")));
        repository.pom("org.example:checks:1.0", "").jar("org.example:checks:1.0",
                TestJava.moduleJar(dir.resolve("checks"), Map.of("module-info.java", "module demo.checks { }")));
    }

    private ProjectModel model(TestProject project) {
        return new ProjectBuild(project.root(), repository.settings(dir.resolve("local"))).model();
    }

    private Path jar(String coordinates) {
        return dir.resolve("local").resolve(TestRepository.path(coordinates, "jar"));
    }

    @Test
    void describesEveryModuleWithoutCompilingIt() {
        var project = new TestProject(dir.resolve("project"))
                .file("lib/src/main/java/module-info.java", """
                        @compote.api.Dependency("org.example:words:1.0")
                        module demo.lib {
                            requires static compote.api;
                            requires transitive demo.words;
                        }
                        """)
                .file("app/src/main/java/module-info.java", """
                        @compote.api.TestDependency("org.example:checks:1.0")
                        module demo.app {
                            requires static compote.api;
                            requires demo.lib;
                        }
                        """)
                .file("app/src/main/java/demo/app/Broken.java", "package demo.app; class Broken {\n")
                .file("app/src/test/java/demo/app/BrokenTest.java", "package demo.app; class BrokenTest {\n");

        var model = model(project);

        assertEquals(List.of("no JUnit test engine among the test dependencies of demo.app: declare one, such as"
                + " @TestDependency(\"org.junit.jupiter:junit-jupiter:6.1.3\")"),
                model.problems().stream().map(Problem::message).toList(), "what compote test would report");
        assertEquals(List.of("demo.lib", "demo.app"), model.modules().stream().map(ProjectModel.Module::name).toList());
        var app = model.modules().getLast();
        var root = project.root().resolve("app");
        assertEquals(root, app.root());
        assertEquals(root.resolve("src/main/java"), app.mainJava());
        assertEquals(root.resolve("src/test/java"), app.testJava());
        assertEquals(root.resolve("build/generated-sources"), app.generatedSources());
        assertEquals(List.of("demo.lib"), app.projectModules());
        var compileOnly = new Use(true, false);
        var everywhere = new Use(true, true);
        assertEquals(List.of(
                new Library("compote.api", ShippedModule.named("compote.api").location(), Compote.NAME, compileOnly,
                        compileOnly),
                new Library("demo.words", jar("org.example:words:1.0"), "org.example:words:1.0", everywhere, everywhere),
                new Library("demo.checks", jar("org.example:checks:1.0"), "org.example:checks:1.0", Use.NONE,
                        everywhere)),
                app.libraries());
        assertFalse(Files.exists(root.resolve("build")), "nothing is compiled");
    }

    @Test
    void keepsWhatResolutionFoundDespiteItsProblems() {
        var project = new TestProject(dir.resolve("project")).moduleInfo("""
                @compote.api.Dependency("org.example:words:1.0")
                @compote.api.Dependency("org.example:missing:1.0")
                module demo.app {
                    requires static compote.api;
                    requires demo.words;
                }
                """);

        var model = model(project);

        assertEquals(1, model.problems().size(), model.problems().toString());
        assertTrue(model.problems().getFirst().message().contains("org.example:missing:1.0"),
                model.problems().getFirst().message());
        assertTrue(model.modules().getFirst().libraries().stream().anyMatch(library -> library.moduleName().equals("demo.words")));
    }

    @Test
    void writesSourceStubsOfTheClassesExtensionsGenerateForIDEs() throws IOException {
        var project = new TestProject(dir.resolve("project"))
                .moduleInfo("module demo.app { requires static compote.indexed; }")
                .file("src/main/java/demo/app/Hello.java", """
                        package demo.app;

                        @compote.indexed.Indexed
                        public class Hello {
                            class Nested {
                            }
                        }
                        """);

        var result = new ProjectBuild(project.root()).compile();

        var generated = result.root().resolve("build/generated-sources");
        var stub = Files.readString(generated.resolve("demo/app/IndexedClasses.java"));
        assertTrue(stub.contains("package demo.app;"), stub);
        assertTrue(stub.contains("class IndexedClasses"), stub);
        assertFalse(Files.exists(generated.resolve("demo/app/Hello.java")), "a class of the project's sources");
        assertFalse(Files.exists(generated.resolve("demo/app/Hello$Nested.java")), "a class nested in one");
        assertFalse(Files.exists(generated.resolve("module-info.java")));
    }
}
