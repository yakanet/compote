package compote.core;

import java.nio.file.Path;
import java.util.List;

/**
 * A successful compilation.
 *
 * @param moduleName  the compiled module
 * @param classes     where the class files were written
 * @param sourceCount how many source files were compiled, module-info.java included
 * @param problems    warnings and notes reported along the way
 */
public record CompileResult(String moduleName, Path classes, int sourceCount, List<Problem> problems) {

    public CompileResult {
        problems = List.copyOf(problems);
    }
}
