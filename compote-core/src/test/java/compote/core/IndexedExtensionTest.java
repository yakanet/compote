package compote.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.instruction.InvokeInstruction;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The example extension shipped with Compote, activated by {@code requires static compote.indexed}. */
class IndexedExtensionTest {

    private static final String MODULE_INFO = """
            module demo.app {
                requires static compote.indexed;
            }
            """;

    private static final String MAIN = """
            package demo;

            public class Main {
                public static void main(String[] args) {
                    for (Class<?> type : demo.app.IndexedClasses.classes()) {
                        System.out.println(type.getName());
                    }
                }
            }
            """;

    @TempDir
    Path dir;

    /** compote.core does not read compote.indexed, so the test names the class instead of using a literal. */
    private static ShippedModule indexedModule() throws ClassNotFoundException {
        return ShippedModule.of(Class.forName("compote.indexed.Indexed"));
    }

    private Problem firstProblem(TestProject project) {
        return assertThrows(BuildException.class, () -> new ProjectBuild(project.root()).compile()).problems().getFirst();
    }

    @Test
    void generatesIndexUsableByTheModuleWithoutRuntimeDependency() throws IOException, ClassNotFoundException {
        TestProject project = new TestProject(dir)
                .moduleInfo(MODULE_INFO)
                .file("src/main/java/demo/Main.java", MAIN)
                .file("src/main/java/demo/plugins/Hello.java", """
                        package demo.plugins;

                        @compote.indexed.Indexed
                        public class Hello {
                            @compote.indexed.Indexed
                            public static class Nested {
                            }
                        }
                        """)
                .file("src/main/java/demo/model/World.java", """
                        package demo.model;

                        @compote.indexed.Indexed
                        public record World(int size) {
                        }
                        """)
                .file("src/main/java/demo/model/NotIndexed.java", """
                        package demo.model;

                        public class NotIndexed {
                        }
                        """);

        CompileResult result = new ProjectBuild(project.root()).compile();

        assertEquals(List.of(), result.problems());
        assertEquals("demo.model.World\ndemo.plugins.Hello\ndemo.plugins.Hello$Nested",
                TestJava.run(result.runtimeModulePath(), "demo.app/demo.Main"));
        assertFalse(result.runtimeModulePath().contains(indexedModule().location()),
                result.runtimeModulePath().toString());
        ClassModel index = ClassFile.of().parse(result.classes().resolve("demo/app/IndexedClasses.class"));
        List<String> calls = index.methods().stream()
                .flatMap(method -> method.code().stream())
                .flatMap(code -> code.elementStream())
                .filter(InvokeInstruction.class::isInstance)
                .map(InvokeInstruction.class::cast)
                .map(call -> call.owner().asInternalName() + "." + call.name().stringValue())
                .toList();
        assertEquals(List.of("java/lang/Object.<init>", "java/util/List.of"), calls);
    }

    @Test
    void generatesEmptyIndexWhenNothingIsIndexed() {
        TestProject project = new TestProject(dir)
                .moduleInfo(MODULE_INFO)
                .file("src/main/java/demo/Main.java", MAIN);

        CompileResult result = new ProjectBuild(project.root()).compile();

        assertEquals("", TestJava.run(result.runtimeModulePath(), "demo.app/demo.Main"));
    }

    @Test
    void staysInactiveInModulesThatDoNotRequireIt() {
        TestProject project = new TestProject(dir)
                .moduleInfo("module demo.app { }\n")
                .file("src/main/java/demo/Hello.java", "package demo;\n\npublic class Hello {\n}\n");

        CompileResult result = new ProjectBuild(project.root()).compile();

        assertFalse(Files.exists(result.classes().resolve("demo/app/IndexedClasses.class")));
    }

    @Test
    void rejectsIndexedClassThatTheIndexCannotReach() {
        TestProject project = new TestProject(dir)
                .moduleInfo(MODULE_INFO)
                .file("src/main/java/demo/Hidden.java", """
                        package demo;

                        @compote.indexed.Indexed
                        class Hidden {
                        }
                        """);

        Problem problem = firstProblem(project);

        assertEquals(dir.resolve("src/main/java/demo/Hidden.java"), problem.location().file());
        assertEquals(4, problem.location().line());
        assertTrue(problem.message().startsWith("@Indexed classes must be public"), problem.message());
    }

    @Test
    void rejectsAbstractIndexedClassOnceAnalyzed() {
        TestProject project = new TestProject(dir)
                .moduleInfo(MODULE_INFO)
                .file("src/main/java/demo/Shape.java", """
                        package demo;

                        @compote.indexed.Indexed
                        public abstract class Shape {
                        }
                        """);

        Problem problem = firstProblem(project);

        assertEquals(4, problem.location().line());
        assertEquals("@Indexed classes must be concrete classes", problem.message());
    }
}
