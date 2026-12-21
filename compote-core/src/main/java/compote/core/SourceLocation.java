package compote.core;

import java.nio.file.Path;

/**
 * A position in a source file. Line and column are 1-based, and 0 when unknown.
 */
public record SourceLocation(Path file, long line, long column) {

    public static SourceLocation ofFile(Path file) {
        return new SourceLocation(file, 0, 0);
    }

    public boolean hasLine() {
        return line > 0;
    }
}
