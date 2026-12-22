package demo.greeter;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.SequencedMap;

/**
 * A properties file, {@code key=value} lines and {@code #} comments, each value with its line,
 * so that every problem names where it is.
 */
record ConfigFile(String name, SequencedMap<String, Entry> entries) {

    record Entry(String value, int line) {
    }

    /** Reads {@code resource} from this module. */
    static ConfigFile read(String resource) {
        var module = ConfigFile.class.getModule();
        try (var in = module.getResourceAsStream(resource)) {
            if (in == null) {
                throw new ConfigException(resource + ": not found in module " + module.getName());
            }
            return parse(resource, new String(in.readAllBytes(), StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    static ConfigFile parse(String name, String text) {
        var file = new ConfigFile(name, new LinkedHashMap<>());
        var lines = text.lines().toList();
        for (var index = 0; index < lines.size(); index++) {
            var line = lines.get(index).strip();
            var number = index + 1;
            if (line.isEmpty() || line.startsWith("#")) {
                continue;
            }
            var equals = line.indexOf('=');
            if (equals < 0) {
                throw new ConfigException(file.at(number) + "expected key=value");
            }
            var key = line.substring(0, equals).strip();
            var first = file.entries.putIfAbsent(key, new Entry(line.substring(equals + 1).strip(), number));
            if (first != null) {
                throw new ConfigException(file.at(number) + key + " is already set at line " + first.line());
            }
        }
        return file;
    }

    /** A line of this file, as the start of a message: {@code name:line: }. */
    String at(int line) {
        return name + ":" + line + ": ";
    }
}
