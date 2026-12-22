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
    void embedsCollectionsRecordsAndArraysBeyondTheCodeLimit() {
        var project = new TestProject(dir).moduleInfo(MODULE_INFO).file("src/main/java/demo/Data.java", """
                package demo;

                import compote.api.Comptime;
                import java.util.ArrayList;
                import java.util.Arrays;
                import java.util.EnumSet;
                import java.util.HashMap;
                import java.util.List;
                import java.util.Map;
                import java.util.Set;
                import java.util.TreeMap;
                import java.util.TreeSet;
                import java.util.function.Supplier;

                public class Data {
                    public record Point(int x, int y, String label) {
                    }

                    record Shape(String name, List<Point> points, int[] weights) {
                    }

                    enum Kind { A, B, C }

                    @Comptime
                    static List<String> names() {
                        return new ArrayList<>(List.of("b", "a"));
                    }

                    @Comptime
                    static Set<Kind> kinds() {
                        return EnumSet.of(Kind.C, Kind.A);
                    }

                    @Comptime
                    static Map<String, Integer> sizes() {
                        var sizes = new HashMap<String, Integer>();
                        sizes.put("two", 2);
                        sizes.put("one", 1);
                        return sizes;
                    }

                    @Comptime
                    static Shape shape() {
                        return new Shape("tri", List.of(new Point(0, 0, "o"), new Point(1, 2, null)), new int[] {3, 4});
                    }

                    @Comptime
                    static int[] big() {
                        var table = new int[100_000];
                        for (var i = 0; i < table.length; i++) {
                            table[i] = i * 7;
                        }
                        return table;
                    }

                    @Comptime
                    static final Supplier<double[]> RATIOS = () -> new double[] {0.5, -1.25};

                    @Comptime
                    static String[] words() {
                        var words = new String[30_000];
                        for (var i = 0; i < words.length; i++) {
                            words[i] = "w" + (i % 1_000);
                        }
                        return words;
                    }

                    @Comptime
                    static boolean[] flags() {
                        var flags = new boolean[200_000];
                        for (var i = 0; i < flags.length; i += 3) {
                            flags[i] = true;
                        }
                        return flags;
                    }

                    @Comptime
                    static List<Point> points() {
                        var points = new ArrayList<Point>();
                        for (var i = 0; i < 20_000; i++) {
                            points.add(new Point(i, -i, "p" + (i % 100)));
                        }
                        return points;
                    }

                    @Comptime
                    static Map<Integer, List<String>> groups() {
                        var groups = new HashMap<Integer, List<String>>();
                        for (var i = 0; i < 5_000; i++) {
                            groups.put(i, List.of("g" + (i % 10), "h"));
                        }
                        return groups;
                    }

                    public static void main(String[] args) {
                        System.out.println(names() + " " + (names() == names()) + " " + immutable(names()));
                        System.out.println(new TreeSet<>(kinds()) + " " + new TreeMap<>(sizes()));
                        System.out.println(shape().name() + " " + shape().points() + " " + Arrays.toString(shape().weights())
                                + " " + (shape() == shape()));
                        System.out.println(big().length + " " + big()[99_999] + " " + (big() == big()) + " "
                                + Arrays.toString(RATIOS.get()));
                        System.out.println(words().length + " " + words()[29_999] + " " + countTrue(flags()) + " "
                                + flags()[199_998] + " " + points().size() + " " + points().get(19_999) + " "
                                + groups().size() + " " + groups().get(4_321) + " " + (points() == points()));
                    }

                    private static int countTrue(boolean[] flags) {
                        var count = 0;
                        for (var flag : flags) {
                            if (flag) {
                                count++;
                            }
                        }
                        return count;
                    }

                    private static boolean immutable(List<String> list) {
                        try {
                            list.add("c");
                            return false;
                        } catch (UnsupportedOperationException e) {
                            return true;
                        }
                    }
                }
                """);

        var result = new ProjectBuild(project.root()).compile();

        assertEquals(List.of(), result.problems());
        assertEquals("""
                [b, a] true true
                [A, C] {one=1, two=2}
                tri [Point[x=0, y=0, label=o], Point[x=1, y=2, label=null]] [3, 4] true
                100000 699993 true [0.5, -1.25]
                30000 w999 66667 true 20000 Point[x=19999, y=-19999, label=p99] 5000 [g1, h] true""", TestJava.run(result.runtimeModulePath(), "demo.app/demo.Data"));
    }

    @Test
    void rejectsValuesTheClassCannotEmbed() {
        var project = new TestProject(dir).moduleInfo(MODULE_INFO)
                .file("src/main/java/demo/hidden/Other.java", """
                        package demo.hidden;

                        public class Other {
                            private static class Secret {
                            }

                            public static Class<?> secret() {
                                return Secret.class;
                            }
                        }
                        """)
                .file("src/main/java/demo/Holder.java", """
                        package demo;

                        import compote.api.Comptime;
                        import demo.hidden.Other;

                        public class Holder {
                            @Comptime
                            static Class<?> hidden() {
                                return Other.secret();
                            }

                            @Comptime
                            static String[] huge() {
                                var words = new String[70_000];
                                for (var i = 0; i < words.length; i++) {
                                    words[i] = "w" + i;
                                }
                                return words;
                            }
                        }
                        """);

        var failure = assertThrows(BuildException.class, () -> new ProjectBuild(project.root()).compile());

        var problems = failure.problems().stream().filter(Problem::isError).toList();
        assertEquals(List.of(8L, 13L), problems.stream().map(problem -> problem.location().line()).toList());
        assertEquals("cannot embed a value of demo.hidden.Other$Secret, which demo.Holder cannot access",
                problems.get(0).message());
        assertEquals("cannot embed @Comptime values in demo.Holder: a class file holds at most 65535 constants, these"
                + " values need more", problems.get(1).message());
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
                    static Object unsupported() {
                        return "x";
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
        assertEquals(List.of(8L, 13L, 18L, 23L, 26L, 29L), errors.stream().map(problem -> problem.location().line()).toList());
        assertEquals(List.of(
                        "@Comptime methods must be static",
                        "@Comptime methods must have no parameters",
                        "@Comptime values must be primitives, their boxes, String, Class, enum constants, records of those,"
                                + " or arrays, Lists, Sets and Maps of those (set elements and map keys: boxes, String, Class or"
                                + " enum constants), found: java.lang.Object",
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
        assertEquals(7, problem.location().line());
        assertEquals("@Comptime value failed: java.lang.IllegalStateException: boom", problem.message());
    }
}
