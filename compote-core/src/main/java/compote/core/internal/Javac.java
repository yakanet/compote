package compote.core.internal;

import compote.core.Compote;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;
import javax.tools.DiagnosticListener;
import javax.tools.JavaCompiler;
import javax.tools.JavaFileObject;
import javax.tools.StandardJavaFileManager;
import javax.tools.ToolProvider;

/** Access to the JDK's compiler, which Compote runs in its own process. */
public final class Javac {

    private Javac() {
    }

    public static JavaCompiler systemCompiler() {
        var compiler = ToolProvider.getSystemJavaCompiler();
        if (compiler == null) {
            throw new IllegalStateException(Compote.NAME + " needs a JDK, not a JRE: no system Java compiler found in "
                    + System.getProperty("java.home"));
        }
        return compiler;
    }

    /**
     * Options shared by every javac task, parsing included: the language level must be the same
     * when reading module-info.java and when compiling.
     */
    public static List<String> baseOptions() {
        return List.of("--release", String.valueOf(Compote.JAVA_RELEASE), "-encoding", "UTF-8");
    }

    /** A file manager with a fixed locale and charset, so that output does not depend on the machine. */
    public static StandardJavaFileManager fileManager(
            JavaCompiler compiler, DiagnosticListener<? super JavaFileObject> listener) {
        return compiler.getStandardFileManager(listener, Locale.ROOT, StandardCharsets.UTF_8);
    }

    /** {@code entries} as one option value, such as that of {@code --module-path}. */
    public static String path(List<Path> entries) {
        return entries.stream().map(Path::toString).collect(Collectors.joining(File.pathSeparator));
    }
}
