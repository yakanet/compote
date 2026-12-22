package compote.core.compile;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sun.source.util.JavacTask;
import compote.core.internal.FileTrees;
import compote.core.internal.Javac;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.SortedMap;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SourceStubsTest {

    @TempDir
    Path dir;

    @Test
    void declaresTheApiOfClassFiles() throws IOException {
        var classes = compile(dir.resolve("original"), Map.of("demo/Generated.java", """
                package demo;

                import java.util.List;
                import java.util.function.Supplier;

                public final class Generated<T extends Comparable<T>> implements Supplier<List<? extends T>> {
                    public static final String NAME = "a \\"quoted\\" name\\n";
                    public static final long SIZE = 42L;
                    public static final char LETTER = 'x';
                    public static final float NOTHING = Float.NaN;
                    public static final Object NOT_CONSTANT = new Object();
                    protected int count;
                    private int hidden;

                    public Generated(T first, T... others) {
                    }

                    Generated() {
                    }

                    @Override
                    public List<? extends T> get() {
                        return List.of();
                    }

                    public static <U> U pick(Class<U> type) throws ReflectiveOperationException {
                        return type.getDeclaredConstructor().newInstance();
                    }

                    private void secret() {
                    }

                    public static class Holder {
                        public static final int[] VALUES = {1, 2};
                    }

                    protected interface Callback {
                        void call(String value);

                        default void twice(String value) {
                            call(value);
                            call(value);
                        }
                    }

                    private static class Hidden {
                    }

                    class Inner {
                    }
                }
                """));

        var stubs = stubs(classes);

        assertEquals(List.of("demo/Generated.java"), List.copyOf(stubs.keySet()));
        var stub = stubs.get("demo/Generated.java");
        assertTrue(stub.contains("public final class Generated<T extends java.lang.Comparable<T>>"
                + " implements java.util.function.Supplier<java.util.List<? extends T>> {"), stub);
        assertTrue(stub.contains("public static final java.lang.String NAME = \"a \\\"quoted\\\" name\\n\";"), stub);
        assertTrue(stub.contains("public static final long SIZE = 42L;"), stub);
        assertTrue(stub.contains("public static final char LETTER = 'x';"), stub);
        assertTrue(stub.contains("public static final float NOTHING = 0.0f/0.0f;"), stub);
        assertTrue(stub.contains("public static final java.lang.Object NOT_CONSTANT = null;"), stub);
        assertTrue(stub.contains("protected int count;"), stub);
        assertTrue(stub.contains("public Generated(T arg0, T... arg1)"), stub);
        assertTrue(stub.contains("public static <U> U pick(java.lang.Class<U> arg0) throws java.lang.ReflectiveOperationException"), stub);
        assertTrue(stub.contains("    public static class Holder {"), stub);
        assertTrue(stub.contains("    protected static interface Callback {"), stub);
        assertTrue(stub.contains("        void call(java.lang.String arg0);"), stub);
        assertTrue(stub.contains("        default void twice(java.lang.String arg0)"), stub);
        assertFalse(stub.contains("hidden"), stub);
        assertFalse(stub.contains("secret"), stub);
        assertFalse(stub.contains("Hidden"), stub);
        assertFalse(stub.contains("Inner"), stub);

        var sources = new TreeMap<String, String>(stubs);
        sources.put("demo/Use.java", """
                package demo;

                class Use {
                    static final String COPY = Generated.NAME;

                    void use(Generated<String> generated) throws ReflectiveOperationException {
                        java.util.List<? extends String> list = generated.get();
                        Generated.Callback callback = value -> { };
                        callback.twice(Generated.Holder.VALUES.length + COPY + Generated.LETTER + Generated.SIZE);
                        new Generated<>("a", "b", "c");
                        Generated.pick(StringBuilder.class);
                    }
                }
                """);
        compile(dir.resolve("stubs"), sources);
    }

    @Test
    void declaresAPrivateConstructorWhenTheClassHasNoVisibleOne() throws IOException {
        var classes = compile(dir.resolve("original"), Map.of("Beans.java", """
                public final class Beans {
                    private Beans() {
                    }

                    public static <T> T get(Class<T> type) {
                        return null;
                    }
                }
                """));

        var stub = stubs(classes).get("Beans.java");

        assertFalse(stub.contains("package"), stub);
        assertTrue(stub.contains("    private Beans() {"), stub);
        assertTrue(stub.contains("    public static <T> T get(java.lang.Class<T> arg0) {"), stub);
    }

    private static SortedMap<String, String> stubs(Map<String, Path> classes) {
        var task = (JavacTask) Javac.systemCompiler().getTask(null, null, null, null, null, null);
        return SourceStubs.of(classes.values(), task.getElements());
    }

    /** Compiles {@code sources} into {@code output} and returns its class files keyed by their relative path. */
    private static Map<String, Path> compile(Path output, Map<String, String> sources) throws IOException {
        var sourceDir = output.resolveSibling(output.getFileName() + "-src");
        var arguments = new ArrayList<>(List.of("-d", output.toString(), "-Xlint:none"));
        for (var source : sources.entrySet()) {
            var file = sourceDir.resolve(source.getKey());
            Files.createDirectories(file.getParent());
            Files.writeString(file, source.getValue());
            arguments.add(file.toString());
        }
        var errors = new ByteArrayOutputStream();
        var status = Javac.systemCompiler().run(null, errors, errors, arguments.toArray(String[]::new));
        assertEquals(0, status, errors.toString());
        var classes = new TreeMap<>(FileTrees.files(output));
        classes.keySet().removeIf(file -> !file.endsWith(".class"));
        return classes;
    }
}
