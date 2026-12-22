package compote.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import compote.core.compile.ShippedModule;
import java.io.IOException;
import java.lang.classfile.Attributes;
import java.lang.classfile.ClassFile;
import java.lang.classfile.Instruction;
import java.lang.classfile.Opcode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** {@code @Comptime}: values computed at build time, in a separate JVM, and embedded in the class files. */
class ComptimeTest {

    private static final String MODULE_INFO = """
            module demo.app {
                requires static compote.api;
            }
            """;

    private static final String TABLES = """
            package demo;

            import compote.api.Comptime;
            import java.util.function.Supplier;

            public class Tables {
                enum Color { RED, GREEN }

                @Comptime
                static int[] squares() {
                    System.out.println("computing squares");
                    var table = new int[5];
                    for (var i = 0; i < table.length; i++) {
                        table[i] = i * i;
                    }
                    return table;
                }

                @Comptime
                private static String greeting() {
                    return "hello " + "world".length();
                }

                @Comptime
                static long big() {
                    return Long.MAX_VALUE - 1;
                }

                @Comptime
                static Color color() {
                    return Color.valueOf("GREEN");
                }

                @Comptime
                static String[][] grid() {
                    return new String[][] {{"a", null}, {"c"}};
                }

                @Comptime
                static final Supplier<Integer> ANSWER = () -> 6 * 7;

                @Comptime
                static final Supplier<Class<?>> TYPE = new Supplier<>() {
                    @Override
                    public Class<?> get() {
                        return Tables.class;
                    }
                };

                @Comptime
                static final Supplier<int[]> SQUARES = Tables::squares;

                public static void main(String[] args) {
                    System.out.println(java.util.Arrays.toString(squares()) + " " + (squares() == squares()));
                    System.out.println(greeting() + " " + big() + " " + color() + " " + java.util.Arrays.deepToString(grid()));
                    System.out.println(ANSWER.get() + " " + TYPE.get().getSimpleName() + " " + (SQUARES.get() == squares()));
                }
            }
            """;

    private static final String EXPECTED_OUTPUT = """
            [0, 1, 4, 9, 16] true
            hello 5 9223372036854775806 GREEN [[a, null], [c]]
            42 Tables true""";

    @TempDir
    Path dir;

    @Test
    void embedsTheValuesOfBothFormsAndDropsTheComputation() throws IOException {
        var project = new TestProject(dir).moduleInfo(MODULE_INFO).file("src/main/java/demo/Tables.java", TABLES);

        var result = new ProjectBuild(project.root()).compile();

        assertEquals(List.of("@Comptime output:\ncomputing squares"), result.problems().stream().map(Problem::message).toList());
        assertEquals(EXPECTED_OUTPUT, TestJava.run(result.runtimeModulePath(), "demo.app/demo.Tables"));
        assertFalse(result.runtimeModulePath().contains(ShippedModule.api().location()), result.runtimeModulePath().toString());
        var tables = ClassFile.of().parse(result.classes().resolve("demo/Tables.class"));
        var squares = tables.methods().stream().filter(method -> method.methodName().equalsString("squares")).findFirst().orElseThrow();
        var kinds = squares.code().orElseThrow().elementStream()
                .filter(Instruction.class::isInstance)
                .map(instruction -> ((Instruction) instruction).opcode().kind())
                .toList();
        assertEquals(List.of(Opcode.Kind.CONSTANT, Opcode.Kind.RETURN), kinds);
        assertTrue(squares.findAttribute(Attributes.runtimeInvisibleAnnotations()).isEmpty());
    }

    @Test
    void javacAloneLeavesTheComputationAtRuntime() throws IOException {
        var jar = dir.resolve("demo.jar");
        Files.write(jar, TestJava.moduleJar(dir.resolve("javac"), List.of(ShippedModule.api().location()),
                Map.of("module-info.java", MODULE_INFO, "demo/Tables.java", TABLES)));

        var output = TestJava.run(List.of(jar), "demo.app/demo.Tables");

        assertEquals("""
                computing squares
                computing squares
                computing squares
                [0, 1, 4, 9, 16] false
                hello 5 9223372036854775806 GREEN [[a, null], [c]]
                computing squares
                computing squares
                42 Tables false""", output);
    }

    @Test
    void rejectsDeclarationsItCannotEvaluate() {
        var project = new TestProject(dir).moduleInfo(MODULE_INFO).file("src/main/java/demo/Bad.java", """
                package demo;

                import compote.api.Comptime;
                import java.util.List;
                import java.util.function.Supplier;

                public class Bad {
                    @Comptime
                    int notStatic() {
                        return 1;
                    }

                    @Comptime
                    static int withParameter(int x) {
                        return x;
                    }

                    @Comptime
                    static List<String> unsupported() {
                        return List.of();
                    }

                    @Comptime
                    static Supplier<String> NOT_FINAL = () -> "x";

                    @Comptime
                    static final Runnable NOT_SUPPLIER = () -> { };

                    @Comptime
                    static final Supplier<String> CALL = make();

                    static Supplier<String> make() {
                        return () -> "x";
                    }
                }
                """);

        var failure = assertThrows(BuildException.class, () -> new ProjectBuild(project.root()).compile());

        var errors = failure.problems().stream().filter(Problem::isError).filter(problem -> problem.location() != null).toList();
        assertEquals(List.of(9L, 14L, 19L, 24L, 27L, 30L), errors.stream().map(problem -> problem.location().line()).toList());
        assertEquals(List.of(
                        "@Comptime methods must be static",
                        "@Comptime methods must have no parameters",
                        "@Comptime values must be primitives, their boxes, String, Class, enum constants or arrays of those,"
                                + " found: java.util.List<java.lang.String>",
                        "@Comptime fields must be static final",
                        "@Comptime fields must be of type java.util.function.Supplier<T>, found: java.lang.Runnable",
                        "@Comptime fields must be initialized by a lambda, a method reference or an anonymous class"),
                errors.stream().map(Problem::message).toList());
    }

    @Test
    void reportsAFailingComputationAtItsDeclaration() {
        var project = new TestProject(dir).moduleInfo(MODULE_INFO).file("src/main/java/demo/Broken.java", """
                package demo;

                import compote.api.Comptime;

                public class Broken {
                    @Comptime
                    static String value() {
                        throw new IllegalStateException("boom");
                    }
                }
                """);

        var problem = assertThrows(BuildException.class, () -> new ProjectBuild(project.root()).compile())
                .problems().getFirst();

        assertEquals(dir.resolve("src/main/java/demo/Broken.java"), problem.location().file());
        assertEquals(8, problem.location().line());
        assertEquals("@Comptime value failed: java.lang.IllegalStateException: boom", problem.message());
    }
}
