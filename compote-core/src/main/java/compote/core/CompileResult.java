package compote.core;

import java.nio.file.Path;
import java.util.List;

/**
 * A successful compilation.
 *
 * @param moduleName         the compiled module
 * @param classes            where the class files were written
 * @param sourceCount        how many source files were compiled, module-info.java included
 * @param dependencyCount    how many libraries were resolved, transitive ones included
 * @param runtimeModulePath  the module path to run the module: its classes, then every resolved jar
 * @param problems           warnings and notes reported along the way
 */
public record CompileResult(
        String moduleName,
        Path classes,
        int sourceCount,
        int dependencyCount,
        List<Path> runtimeModulePath,
        List<Problem> problems) {

    public CompileResult {
        runtimeModulePath = List.copyOf(runtimeModulePath);
        problems = List.copyOf(problems);
    }
}
