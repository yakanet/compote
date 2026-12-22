package compote.comptime.evaluator;

import java.lang.reflect.Array;
import java.util.Optional;
import java.util.Set;

/**
 * The values {@code @Comptime} can embed in a class file, checked on declared types while
 * compiling and on actual values once computed.
 */
public final class SupportedValues {

    public static final String DESCRIPTION = "primitives, their boxes, String, Class, enum constants or arrays of those";

    /** The classes supported besides primitives, enums and arrays, by name. */
    public static final Set<String> CLASS_NAMES = Set.of(
            "java.lang.String", "java.lang.Class", "java.lang.Boolean", "java.lang.Byte", "java.lang.Short",
            "java.lang.Character", "java.lang.Integer", "java.lang.Long", "java.lang.Float", "java.lang.Double");

    private SupportedValues() {
    }

    /** Why {@code value} cannot be embedded, if it cannot; {@code null} can. */
    static Optional<String> problemWith(Object value) {
        if (value == null || value instanceof Enum<?>) {
            return Optional.empty();
        }
        if (value instanceof Class<?> type && type.describeConstable().isEmpty()) {
            return Optional.of("cannot embed " + type + ", which has no name in a class file");
        }
        if (value.getClass().isArray()) {
            for (var index = 0; index < Array.getLength(value); index++) {
                var problem = problemWith(Array.get(value, index));
                if (problem.isPresent()) {
                    return problem;
                }
            }
            return Optional.empty();
        }
        if (CLASS_NAMES.contains(value.getClass().getName())) {
            return Optional.empty();
        }
        return Optional.of("@Comptime values must be " + DESCRIPTION + ", found: " + value.getClass().getName());
    }
}
