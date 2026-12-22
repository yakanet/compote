package compote.intellij;

import com.intellij.execution.filters.Filter;
import com.intellij.execution.filters.OpenFileHyperlinkInfo;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.LocalFileSystem;
import java.nio.file.Path;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Links the {@code file:line} of each problem Compote prints in a console, such as {@code
 * src/main/java/demo/App.java:12: error: ...}, to the file, at the line.
 *
 * @param directory the project directory, which Compote prints paths relative to
 */
public record ProblemFilter(Project project, Path directory) implements Filter {

    private static final Pattern LOCATION = Pattern.compile(
            "(?<file>[^\\s:][^:]*\\.java):(?<line>\\d+): (?<severity>error|warning|note): (?<message>.*)");

    /**
     * A problem as Compote prints it: {@code <file>:<line>: <severity>: <message>}.
     *
     * @param file     as printed: relative to the project directory, or absolute
     * @param line     counted from 1
     * @param end      where the place ends in the line, after the line number
     * @param severity {@code error}, {@code warning} or {@code note}
     * @param message  the first line of the message
     */
    public record Link(String file, int line, int end, String severity, String message) {
    }

    public static Optional<Link> link(String line) {
        var matcher = LOCATION.matcher(line);
        if (!matcher.lookingAt()) {
            return Optional.empty();
        }
        return Optional.of(new Link(matcher.group("file"), Integer.parseInt(matcher.group("line")), matcher.end("line"),
                matcher.group("severity"), matcher.group("message")));
    }

    @Override
    public Result applyFilter(String line, int entireLength) {
        var lineStart = entireLength - line.length();
        return link(line).flatMap(link -> Optional.ofNullable(LocalFileSystem.getInstance()
                        .findFileByNioFile(directory.resolve(link.file())))
                .map(file -> new Result(lineStart, lineStart + link.end(), new OpenFileHyperlinkInfo(project, file, link.line() - 1))))
                .orElse(null);
    }
}
