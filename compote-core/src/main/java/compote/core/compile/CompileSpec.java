package compote.core.compile;

import compote.api.spi.CompoteExtension;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Everything one javac task needs, decided before compiling.
 *
 * @param moduleName the name of the module compiled
 * @param modulePath the jars and directories of the module path, in order
 * @param sources    the source files, module-info.java included
 * @param classes    the output directory, emptied before compiling
 * @param resources  the files copied into {@code classes} before compiling, keyed by their path there
 * @param extensions the extensions active in the module, installed in order; javac discovers
 *                   no processor by itself
 * @param sourceRoot        the directory of the sources, for the extensions working after javac
 * @param runtimeModulePath what the module runs with, its classes first, for the same extensions
 * @param patch             present when the sources are not a module of their own but patch the
 *                          module named, already compiled on the module path, as tests do
 * @param generatedSources  where to write the API of the classes extensions generate, for IDEs, when present
 */
public record CompileSpec(String moduleName, List<Path> modulePath, List<Path> sources, Path classes,
                          Map<String, Path> resources, List<CompoteExtension> extensions, Path sourceRoot,
                          List<Path> runtimeModulePath, Optional<Patch> patch, Optional<Path> generatedSources) {

    /**
     * Sources compiled into a module that is already compiled, from {@code sourceRoot}.
     *
     * @param reads the modules of the path the sources may use beyond those the module requires
     */
    public record Patch(List<String> reads) {

        public Patch {
            reads = List.copyOf(reads);
        }
    }

    public CompileSpec {
        modulePath = List.copyOf(modulePath);
        sources = List.copyOf(sources);
        resources = Map.copyOf(resources);
        extensions = List.copyOf(extensions);
        runtimeModulePath = List.copyOf(runtimeModulePath);
    }
}
