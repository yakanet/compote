package compote.core.pom;

import compote.core.SourceLocation;
import compote.core.repository.ResolutionException;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Replaces {@code ${name}} in POM values. {@link #apply} fails on an unknown name;
 * {@link #lenient} leaves it as is, as Maven does, for values that may never be used: they are
 * checked with {@link #requireResolved} where they are.
 *
 * @param values the known names and their values
 */
record Interpolator(Map<String, String> values) {

    private static final Pattern EXPRESSION = Pattern.compile("\\$\\{([^}]+)}");
    private static final int MAX_DEPTH = 10;

    Interpolator {
        values = Map.copyOf(values);
    }

    /** Interpolates {@code text}, which may be {@code null}; an unknown name is an error. */
    String apply(String text, SourceLocation location) {
        return interpolate(text, location, true);
    }

    /** Interpolates {@code text}, which may be {@code null}, leaving unknown names as they are. */
    String lenient(String text, SourceLocation location) {
        return interpolate(text, location, false);
    }

    /** Fails on a value {@link #lenient} left an unknown name in, now that it is used. */
    static void requireResolved(String value, SourceLocation location) {
        if (value == null || !value.contains("${")) {
            return;
        }
        var matcher = EXPRESSION.matcher(value);
        if (matcher.find()) {
            throw unresolved(matcher.group(1), location);
        }
    }

    private String interpolate(String text, SourceLocation location, boolean strict) {
        if (text == null || !text.contains("${")) {
            return text;
        }
        return interpolate(text, location, 0, strict);
    }

    private String interpolate(String text, SourceLocation location, int depth, boolean strict) {
        if (depth > MAX_DEPTH) {
            throw new ResolutionException("property values refer to each other in a cycle: " + text, location);
        }
        var matcher = EXPRESSION.matcher(text);
        var result = new StringBuilder();
        while (matcher.find()) {
            var value = values.get(matcher.group(1));
            if (value == null) {
                if (strict) {
                    throw unresolved(matcher.group(1), location);
                }
                matcher.appendReplacement(result, Matcher.quoteReplacement(matcher.group()));
                continue;
            }
            matcher.appendReplacement(result, Matcher.quoteReplacement(interpolate(value, location, depth + 1, strict)));
        }
        matcher.appendTail(result);
        return result.toString();
    }

    private static ResolutionException unresolved(String name, SourceLocation location) {
        return new ResolutionException("unresolved property ${" + name + "}", location);
    }
}
