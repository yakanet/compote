package demo.logs;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.stream.Collectors;

/** Reads access logs, from the files given or from the standard input, and prints a summary. */
public final class Main {

    private Main() {
    }

    public static void main(String[] args) throws IOException {
        System.out.print(summary(lines(args)));
    }

    private static List<String> lines(String[] files) throws IOException {
        if (files.length == 0) {
            return new BufferedReader(new InputStreamReader(System.in)).lines().toList();
        }
        var lines = new ArrayList<String>();
        for (var file : files) {
            lines.addAll(Files.readAllLines(Path.of(file)));
        }
        return lines;
    }

    static String summary(List<String> lines) {
        var requests = lines.stream().flatMap(line -> Request.parse(line).stream()).toList();
        var out = new StringBuilder();
        out.append(requests.size()).append(" requests");
        if (requests.size() < lines.size()) {
            out.append(", ").append(lines.size() - requests.size()).append(" lines skipped");
        }
        out.append('\n');
        count(requests, request -> request.status() / 100 + "xx")
                .forEach((statusClass, count) -> out.append(statusClass).append(' ').append(count).append('\n'));
        count(requests, Request::path).entrySet().stream()
                .sorted(Map.Entry.<String, Long>comparingByValue().reversed())
                .limit(3)
                .forEach(entry -> out.append(entry.getValue()).append(' ').append(entry.getKey()).append('\n'));
        return out.toString();
    }

    /** Sorted by key, so that paths requested as often come out in the same order on every run. */
    private static Map<String, Long> count(List<Request> requests, Function<Request, String> key) {
        return requests.stream().collect(Collectors.groupingBy(key, TreeMap::new, Collectors.counting()));
    }
}
