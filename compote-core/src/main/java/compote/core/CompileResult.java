package compote.core;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

/**
 * A successful compilation.
 *
 * @param moduleName         the compiled module
 * @param root               the directory of the module
 * @param classes            where the class files were written
 * @param sourceCount        how many source files were compiled, module-info.java included
 * @param dependencyCount    how many libraries were resolved, transitive ones included
 * @param runtimeModulePath  the module path to run the module: its classes, then every resolved jar
 * @param mainClass          the class {@code @MainClass} names, or else the only class with a main method
 * @param mainClasses        the classes with a static main method (see {@code MainMethods}), sorted
 * @param problems           warnings and notes reported along the way
 */
public record CompileResult(
        String moduleName,
        Path root,
        Path classes,
        int sourceCount,
        int dependencyCount,
        List<Path> runtimeModulePath,
        Optional<String> mainClass,
        List<String> mainClasses,
        List<Problem> problems) {

    public CompileResult {
        runtimeModulePath = List.copyOf(runtimeModulePath);
        mainClasses = List.copyOf(mainClasses);
        problems = List.copyOf(problems);
    }
}
