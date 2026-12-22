package demo.logs;

import java.util.Optional;
import java.util.regex.Pattern;

/** One line of an access log in the Common Log Format, as written by Apache httpd or nginx. */
record Request(String address, String method, String path, int status) {

    private static final String ADDRESS = "(?<address>\\d{1,3}(?:\\.\\d{1,3}){3})";
    private static final String TIME = "\\[[^\\]]+\\]";
    private static final String REQUEST = "\"(?<method>[A-Z]+) (?<path>\\S+) HTTP/[\\d.]+\"";
    private static final String STATUS = "(?<status>\\d{3})";

    /** Assembled from constants: the build checks the whole expression, not only its parts. */
    private static final Pattern LINE = Pattern.compile(ADDRESS + " \\S+ \\S+ " + TIME + " " + REQUEST
            + " " + STATUS + " (?:\\d+|-)");

    /** The request on {@code line}, empty when the line is not in the Common Log Format. */
    static Optional<Request> parse(String line) {
        var matcher = LINE.matcher(line);
        if (!matcher.lookingAt()) { // anchored at the start of the line
            return Optional.empty();
        }
        var path = matcher.group("path").replaceFirst("\\?.*", "");
        return Optional.of(new Request(matcher.group("address"), matcher.group("method"), path,
                Integer.parseInt(matcher.group("status"))));
    }
}
