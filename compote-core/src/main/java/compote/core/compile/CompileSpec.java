package compote.core.compile;

import compote.api.spi.CompoteExtension;
import java.nio.file.Path;
import java.util.List;

/**
 * Everything one javac task needs, decided before compiling.
 *
 * @param moduleName the name of the module compiled
 * @param modulePath the jars and directories of the module path, in order
 * @param sources    the source files, module-info.java included
 * @param classes    the output directory, emptied before compiling
 * @param extensions the extensions active in the module, installed in order; javac discovers
 *                   no processor by itself
 * @param sourceRoot        the directory of the sources, for the extensions working after javac
 * @param runtimeModulePath what the module runs with, its classes first, for the same extensions
 */
public record CompileSpec(String moduleName, List<Path> modulePath, List<Path> sources, Path classes,
                          List<CompoteExtension> extensions, Path sourceRoot, List<Path> runtimeModulePath) {

    public CompileSpec {
        modulePath = List.copyOf(modulePath);
        sources = List.copyOf(sources);
        extensions = List.copyOf(extensions);
        runtimeModulePath = List.copyOf(runtimeModulePath);
    }
}
