package compote.core.internal;

import compote.core.Problem;
import compote.core.SourceLocation;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import javax.tools.Diagnostic;
import javax.tools.JavaFileObject;

/** Turns javac diagnostics into {@link Problem}s. */
public final class JavacDiagnostics {

    private JavacDiagnostics() {
    }

    public static Problem toProblem(Diagnostic<? extends JavaFileObject> diagnostic) {
        return new Problem(severity(diagnostic.getKind()), location(diagnostic), diagnostic.getMessage(Locale.ROOT));
    }

    public static List<Problem> errors(List<? extends Diagnostic<? extends JavaFileObject>> diagnostics) {
        return diagnostics.stream()
                .filter(diagnostic -> diagnostic.getKind() == Diagnostic.Kind.ERROR)
                .map(JavacDiagnostics::toProblem)
                .toList();
    }

    private static SourceLocation location(Diagnostic<? extends JavaFileObject> diagnostic) {
        if (diagnostic.getSource() == null) {
            return null;
        }
        return new SourceLocation(
                Path.of(diagnostic.getSource().toUri()),
                Math.max(diagnostic.getLineNumber(), 0),
                Math.max(diagnostic.getColumnNumber(), 0));
    }

    private static Problem.Severity severity(Diagnostic.Kind kind) {
        return switch (kind) {
            case ERROR -> Problem.Severity.ERROR;
            case WARNING, MANDATORY_WARNING -> Problem.Severity.WARNING;
            case NOTE, OTHER -> Problem.Severity.NOTE;
        };
    }
}
