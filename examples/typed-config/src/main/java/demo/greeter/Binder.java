package demo.greeter;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Fills a record from a {@link ConfigFile} by reflection: each component is the key of its name
 * in kebab case, a nested record a prefix. Called from a {@code @Comptime} method, it runs while
 * the module is built, never at runtime.
 *
 * @param used the keys read so far: any other key of the file is a mistake, such as a typo
 * @param problems every problem found, so that a typo shows as both the key missing and the key unknown
 */
record Binder(ConfigFile file, Set<String> used, List<String> problems) {

    static <T extends Record> T bind(Class<T> type, ConfigFile file) {
        var binder = new Binder(file, new HashSet<>(), new ArrayList<>());
        var value = binder.record(type, "");
        binder.findUnknownKeys();
        if (!binder.problems.isEmpty()) {
            throw new ConfigException(String.join("; ", binder.problems));
        }
        return type.cast(value);
    }

    private Object record(Class<?> type, String prefix) {
        var components = type.getRecordComponents();
        var types = new Class<?>[components.length];
        var values = new Object[components.length];
        for (var index = 0; index < components.length; index++) {
            types[index] = components[index].getType();
            values[index] = value(types[index], prefix + kebabCase(components[index].getName()));
        }
        if (!problems.isEmpty()) {
            return null; // bind throws with the problems: nothing will use this record
        }
        try {
            return type.getDeclaredConstructor(types).newInstance(values);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("cannot create " + type.getName(), e);
        }
    }

    private Object value(Class<?> type, String key) {
        if (type.isRecord()) {
            return record(type, key + ".");
        }
        var entry = file.entries().get(key);
        if (entry == null) {
            problems.add(file.name() + ": missing key " + key);
            return null;
        }
        used.add(key);
        try {
            return convert(type, entry.value());
        } catch (IllegalArgumentException e) {
            problems.add(file.at(entry.line()) + key + ": " + e.getMessage());
            return null;
        }
    }

    private static Object convert(Class<?> type, String value) {
        if (type == String.class) {
            return value;
        }
        if (type == int.class) {
            return integer(value);
        }
        if (type.isEnum()) {
            return constant(type, value);
        }
        throw new IllegalArgumentException("unsupported type " + type.getName());
    }

    private static int integer(String value) {
        try {
            return Integer.parseInt(value);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("\"" + value + "\" is not an integer");
        }
    }

    private static Object constant(Class<?> type, String value) {
        var names = new ArrayList<String>();
        for (var constant : type.getEnumConstants()) {
            var name = ((Enum<?>) constant).name();
            if (name.equalsIgnoreCase(value)) {
                return constant;
            }
            names.add(name.toLowerCase(Locale.ROOT));
        }
        throw new IllegalArgumentException("\"" + value + "\" is not one of " + String.join(", ", names));
    }

    private void findUnknownKeys() {
        file.entries().forEach((key, entry) -> {
            if (!used.contains(key)) {
                problems.add(file.at(entry.line()) + "unknown key " + key);
            }
        });
    }

    /** {@code maxNameLength} as {@code max-name-length}. */
    private static String kebabCase(String name) {
        return name.replaceAll("([a-z0-9])([A-Z])", "$1-$2").toLowerCase(Locale.ROOT);
    }
}
