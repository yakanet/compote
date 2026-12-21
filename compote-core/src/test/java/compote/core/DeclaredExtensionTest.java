package compote.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import compote.core.compile.ShippedModule;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Extensions declared with {@code @Extension}, resolved and loaded into a module layer of their own. */
class DeclaredExtensionTest {

    /** Warns once per analyzed class, naming the module being compiled. */
    private static final String HELLO_EXTENSION = """
            package hello.ext;

            import com.sun.source.util.TaskEvent;
            import com.sun.source.util.TaskListener;
            import com.sun.source.util.Trees;
            import compote.api.spi.Compilation;
            import compote.api.spi.CompoteExtension;
            import javax.tools.Diagnostic;

            public final class Hello implements CompoteExtension {
                @Override
                public String annotationModule() {
                    return "hello.ext";
                }

                @Override
                public void install(Compilation compilation) {
                    var trees = Trees.instance(compilation.task());
                    compilation.task().addTaskListener(new TaskListener() {
                        @Override
                        public void finished(TaskEvent event) {
                            // module-info is analyzed too, as a class element without a tree.
                            if (event.getKind() == TaskEvent.Kind.ANALYZE && event.getTypeElement() != null
                                    && trees.getTree(event.getTypeElement()) != null) {
                                trees.printMessage(Diagnostic.Kind.WARNING,
                                        "hello " + compilation.moduleName() + "/" + event.getTypeElement().getSimpleName(),
                                        trees.getTree(event.getTypeElement()), event.getCompilationUnit());
                            }
                        }
                    });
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
        var extension = TestJava.moduleJar(dir.resolve("ext-build"), List.of(ShippedModule.api().location()), Map.of(
                "module-info.java", """
                        module hello.ext {
                            requires compote.api;
                            requires jdk.compiler;
                            provides compote.api.spi.CompoteExtension with hello.ext.Hello;
                        }
                        """,
                "hello/ext/Hello.java", HELLO_EXTENSION));
        repository.pom("org.example:hello-ext:1.0", "").jar("org.example:hello-ext:1.0", extension);
        repository.library("org.example:plain:1.0", "");
        project = new TestProject(dir.resolve("app"))
                .file("src/main/java/demo/Main.java", "package demo;\n\npublic class Main {\n}\n");
    }

    private ProjectBuild build() {
        return new ProjectBuild(project.root(), repository.settings(dir.resolve("local")));
    }

    private Problem firstProblem() {
        return assertThrows(BuildException.class, () -> build().compile()).problems().getFirst();
    }

    private TestProject declaring(String coordinates) {
        return project.moduleInfo("""
                import compote.api.Extension;

                @Extension("%s")
                module demo.app {
                    requires static compote.api;
                }
                """.formatted(coordinates));
    }

    @Test
    void runsDeclaredExtensionWithoutPuttingItOnTheModulePath() {
        declaring("org.example:hello-ext:1.0");

        var result = build().compile();

        var warnings = result.problems().stream().filter(problem -> !problem.isError()).toList();
        assertEquals(List.of("hello demo.app/Main"), warnings.stream().map(Problem::message).toList());
        assertEquals(project.root().resolve("src/main/java/demo/Main.java"), warnings.getFirst().location().file());
        assertEquals(3, warnings.getFirst().location().line());
        assertEquals(0, result.dependencyCount());
        assertFalse(result.runtimeModulePath().stream().anyMatch(path -> path.toString().contains("hello-ext")),
                result.runtimeModulePath().toString());
    }

    @Test
    void reportsDeclaredModuleThatProvidesNoExtension() {
        declaring("org.example:plain:1.0");

        var problem = firstProblem();

        assertEquals(3, problem.location().line());
        assertEquals("org.example:plain:1.0 (module org.example.plain) provides no compote.api.spi.CompoteExtension",
                problem.message());
    }

    @Test
    void reportsExtensionMissingFromTheRepositoryAtItsDeclaration() {
        declaring("org.example:missing:1.0");

        var problem = firstProblem();

        assertEquals(3, problem.location().line());
        assertTrue(problem.message().contains("org.example:missing:1.0"), problem.message());
    }
}
