package compote.core;

import java.nio.file.Path;
import java.util.Locale;

/**
 * An error, warning or note about the build, tied to a source location when there is one.
 *
 * @param location where the problem is, or {@code null} when it concerns no file
 */
public record Problem(Severity severity, SourceLocation location, String message) {

    public enum Severity { ERROR, WARNING, NOTE }

    public static Problem error(SourceLocation location, String message) {
        return new Problem(Severity.ERROR, location, message);
    }

    public static Problem warning(SourceLocation location, String message) {
        return new Problem(Severity.WARNING, location, message);
    }

    public static Problem note(SourceLocation location, String message) {
        return new Problem(Severity.NOTE, location, message);
    }

    public boolean isError() {
        return severity == Severity.ERROR;
    }

    /**
     * Formats the problem like javac does: {@code path:line: error: message}.
     *
     * @param base directory that paths are shown relative to, when they are inside it
     */
    public String format(Path base) {
        var text = new StringBuilder();
        if (location != null) {
            text.append(displayPath(location.file(), base));
            if (location.hasLine()) {
                text.append(':').append(location.line());
            }
            text.append(": ");
        }
        return text.append(severity.name().toLowerCase(Locale.ROOT)).append(": ").append(message).toString();
    }

    /** {@code file} relative to {@code base} when it is inside it, unchanged otherwise. */
    public static Path displayPath(Path file, Path base) {
        var absoluteBase = base.toAbsolutePath().normalize();
        if (file.isAbsolute() && file.startsWith(absoluteBase)) {
            return absoluteBase.relativize(file);
        }
        return file;
    }
}
