package compote.core.resolve;

import compote.core.SourceLocation;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Replaces {@code ${name}} in POM values; an unknown name is an error, never left as is. */
final class Interpolator {

    private static final Pattern EXPRESSION = Pattern.compile("\\$\\{([^}]+)}");
    private static final int MAX_DEPTH = 10;

    private final Map<String, String> values;

    Interpolator(Map<String, String> values) {
        this.values = Map.copyOf(values);
    }

    /** Interpolates {@code text}, which may be {@code null}. */
    String apply(String text, SourceLocation location) {
        if (text == null || !text.contains("${")) {
            return text;
        }
        return apply(text, location, 0);
    }

    private String apply(String text, SourceLocation location, int depth) {
        if (depth > MAX_DEPTH) {
            throw new ResolutionException("property values refer to each other in a cycle: " + text, location);
        }
        Matcher matcher = EXPRESSION.matcher(text);
        StringBuilder result = new StringBuilder();
        while (matcher.find()) {
            String name = matcher.group(1);
            String value = values.get(name);
            if (value == null) {
                throw new ResolutionException("unresolved property ${" + name + "}", location);
            }
            matcher.appendReplacement(result, Matcher.quoteReplacement(apply(value, location, depth + 1)));
        }
        matcher.appendTail(result);
        return result.toString();
    }
}
