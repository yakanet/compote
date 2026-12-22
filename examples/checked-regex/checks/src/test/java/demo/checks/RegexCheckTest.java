package demo.checks;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.sun.source.util.JavacTask;
import com.sun.source.util.Trees;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.util.List;
import javax.tools.Diagnostic;
import javax.tools.DiagnosticCollector;
import javax.tools.JavaFileObject;
import javax.tools.SimpleJavaFileObject;
import javax.tools.ToolProvider;
import org.junit.jupiter.api.Test;

/** Runs the check in a javac of its own, on sources held in memory: an extension is tested like any code. */
class RegexCheckTest {

    /** The errors javac reports for {@code body}, the body of a class starting at line 4, as "line: message". */
    private static List<String> errors(String body) {
        var source = new SimpleJavaFileObject(URI.create("string:///demo/Sample.java"), JavaFileObject.Kind.SOURCE) {
            @Override
            public CharSequence getCharContent(boolean ignoreEncodingErrors) {
                return """
                       package demo;
                       import java.util.regex.Pattern;
                       class Sample {
                       """ + body + """
                       }
                       """;
            }
        };
        var diagnostics = new DiagnosticCollector<JavaFileObject>();
        var task = (JavacTask) ToolProvider.getSystemJavaCompiler()
                .getTask(null, null, diagnostics, List.of(), null, List.of(source));
        task.addTaskListener(new RegexCheck(Trees.instance(task)));
        try {
            task.analyze();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return diagnostics.getDiagnostics().stream()
                .filter(diagnostic -> diagnostic.getKind() == Diagnostic.Kind.ERROR)
                .map(diagnostic -> diagnostic.getLineNumber() + ": " + diagnostic.getMessage(null))
                .toList();
    }

    @Test
    void acceptsValidExpressions() {
        assertEquals(List.of(), errors("""
                Pattern date = Pattern.compile("\\\\d{4}-\\\\d{2}-\\\\d{2}");
                boolean word = "abc".matches("[a-z]+");
                """));
    }

    @Test
    void reportsAnInvalidLiteralAtItsLine() {
        assertEquals(List.of("5: invalid regular expression \"(a|b\": Unclosed group at index 4"), errors("""
                Pattern ok = Pattern.compile("a|b");
                Pattern broken = Pattern.compile("(a|b");
                """));
    }

    @Test
    void checksTheRegexMethodsOfString() {
        assertEquals(List.of("4: invalid regular expression \"?\": Dangling meta character '?' at index 0",
                "5: invalid regular expression \"[\": Unclosed character class at index 0"), errors("""
                String[] parts = "a?b".split("?");
                String fixed = "a[b".replaceAll("[", "");
                """));
    }

    @Test
    void checksPatternMatchesAndNestedClasses() {
        assertEquals(List.of("4: invalid regular expression \"(\": Unclosed group at index 1",
                "6: invalid regular expression \"[\": Unclosed character class at index 0"), errors("""
                boolean found = Pattern.matches("(", "x");
                static class Nested {
                    Runnable later = () -> "a".split("[");
                }
                """));
    }

    @Test
    void foldsConstantsAssembledFromParts() {
        assertEquals(List.of("6: invalid regular expression \"(\\d+ (?<unit>[a-z]+)\": Unclosed group at index 20"),
                errors("""
                static final String NUMBER = "(\\\\d+";
                static final String UNIT = "(?<unit>[a-z]+)";
                Pattern size = Pattern.compile(NUMBER + " " + UNIT);
                """));
    }

    @Test
    void followsConstantFlags() {
        assertEquals(List.of("5: invalid regular expression \"(\": Unclosed group at index 1"), errors("""
                Pattern literal = Pattern.compile("(", Pattern.LITERAL | Pattern.CASE_INSENSITIVE);
                Pattern group = Pattern.compile("(", Pattern.CASE_INSENSITIVE);
                """));
    }

    @Test
    void leavesExpressionsKnownOnlyAtRuntime() {
        assertEquals(List.of(), errors("""
                Pattern fromArgument(String regex) { return Pattern.compile(regex); }
                Pattern withFlags(int flags) { return Pattern.compile("(", flags); }
                """));
    }
}
