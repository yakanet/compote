package compote.core;

import java.nio.file.Path;
import java.util.List;
import javax.annotation.processing.Processor;

/**
 * Everything one javac task needs, decided before compiling.
 *
 * @param modulePath the jars and directories of the module path, in order
 * @param sources    the source files, module-info.java included
 * @param classes    the output directory, emptied before compiling
 * @param processors the annotation processors of the extensions active in the module; javac
 *                   discovers none by itself
 */
public record CompileSpec(List<Path> modulePath, List<Path> sources, Path classes, List<Processor> processors) {

    public CompileSpec {
        modulePath = List.copyOf(modulePath);
        sources = List.copyOf(sources);
        processors = List.copyOf(processors);
    }
}
