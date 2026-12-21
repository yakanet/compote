package compote.core;

import java.nio.file.Path;
import java.util.List;

/**
 * Everything one javac task needs, decided before compiling.
 *
 * @param modulePath the jars and directories of the module path, in order
 * @param sources    the source files, module-info.java included
 * @param classes    the output directory, emptied before compiling
 */
public record CompileSpec(List<Path> modulePath, List<Path> sources, Path classes) {

    public CompileSpec {
        modulePath = List.copyOf(modulePath);
        sources = List.copyOf(sources);
    }
}
