package compote.core;

import java.nio.file.Path;

/**
 * A module compiled and packaged.
 *
 * @param compiled the compilation
 * @param jar      the jar written
 */
public record PackageResult(CompileResult compiled, Path jar) {
}
