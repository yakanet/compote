package compote.api.spi;

import java.nio.file.Path;
import java.util.List;

/** A module javac compiled without error, for work on its class files. */
public interface CompiledModule {

    String moduleName();

    /** The class files, which may be rewritten in place. */
    Path classes();

    /** The source root, to locate problems. */
    Path sources();

    /** What the module runs with, its classes first. */
    List<Path> runtimeModulePath();

    /** Fails the build with {@code message} at {@code line} of {@code file}. */
    void error(Path file, long line, String message);

    /** Shows {@code message} without failing the build. */
    void note(String message);
}
