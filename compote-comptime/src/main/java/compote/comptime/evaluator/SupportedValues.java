package compote.comptime.evaluator;

import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.reflect.Array;
import java.lang.reflect.RecordComponent;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

/**
 * The values {@code @Comptime} can embed in a class file, checked on declared types while
 * compiling and on actual values once computed; also how the evaluator reads records and orders
 * sets, so that the class files written do not depend on hashing.
 */
public final class SupportedValues {

    /** The values that may be set elements and map keys. */
    public static final String KEYS = "boxes, String, Class or enum constants";

    public static final String DESCRIPTION = "primitives, their boxes, String, Class, enum constants, records of"
            + " those, or arrays, Lists, Sets and Maps of those (set elements and map keys: " + KEYS + ")";

    /** The classes that are scalars besides primitives and enums, by name; they also serve as set elements and map keys. */
    public static final Set<String> SCALAR_CLASSES = Set.of(
            "java.lang.String", "java.lang.Class", "java.lang.Boolean", "java.lang.Byte", "java.lang.Short",
            "java.lang.Character", "java.lang.Integer", "java.lang.Long", "java.lang.Float", "java.lang.Double");

    private static final Comparator<Object> CANONICAL = (left, right) -> compare(left, right);

    private SupportedValues() {
    }

    /**
     * Why {@code value} cannot be embedded by code of the class {@code host} looks up, if it
     * cannot. {@code null} can, except inside a collection, which the immutable factories reject.
     */
    static Optional<String> problemWith(Object value, MethodHandles.Lookup host) {
        return switch (value) {
            case null -> Optional.empty();
            case Class<?> type when type.describeConstable().isEmpty() -> Optional.of("cannot embed " + type
                    + ", which has no name in a class file");
            case Class<?> type -> inaccessible(type, host);
            case Enum<?> constant -> inaccessible(constant.getDeclaringClass(), host);
            case Record record -> recordProblem(record, host);
            case List<?> list -> elementsProblem(list, host);
            case Set<?> set -> keysProblem(set, host).or(() -> elementsProblem(set, host));
            case Map<?, ?> map -> keysProblem(map.keySet(), host).or(() -> elementsProblem(map.values(), host));
            case Object array when array.getClass().isArray() -> arrayProblem(array, host);
            case Object scalar when isScalar(scalar) -> Optional.empty();
            default -> Optional.of("@Comptime values must be " + DESCRIPTION + ", found: " + value.getClass().getName());
        };
    }

    /** Whether {@code value}, not null, is embedded as a single constant: a box, String, Class or enum constant. */
    static boolean isScalar(Object value) {
        return value instanceof Enum<?> || SCALAR_CLASSES.contains(value.getClass().getName());
    }

    /** The values of the components of {@code record}, in declaration order. */
    static List<Object> components(Record record) {
        var values = new ArrayList<Object>();
        for (var component : record.getClass().getRecordComponents()) {
            try {
                var accessor = component.getAccessor();
                accessor.setAccessible(true);
                values.add(accessor.invoke(record));
            } catch (ReflectiveOperationException | RuntimeException e) {
                throw new IllegalStateException("cannot read " + component, e);
            }
        }
        return values;
    }

    /** {@code values} in a fixed order: natural order, classes by name. */
    static List<Object> canonicalOrder(Collection<?> values) {
        return values.stream().sorted(CANONICAL).collect(Collectors.toUnmodifiableList());
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static int compare(Object left, Object right) {
        if (left instanceof Class<?> leftType && right instanceof Class<?> rightType) {
            return leftType.getName().compareTo(rightType.getName());
        }
        return ((Comparable) left).compareTo(right);
    }

    private static Optional<String> recordProblem(Record record, MethodHandles.Lookup host) {
        var type = record.getClass();
        var problem = inaccessible(type, host);
        if (problem.isPresent()) {
            return problem;
        }
        var parameters = Arrays.stream(type.getRecordComponents()).map(RecordComponent::getType).toArray(Class<?>[]::new);
        try {
            host.findConstructor(type, MethodType.methodType(void.class, parameters));
        } catch (NoSuchMethodException | IllegalAccessException e) {
            return Optional.of("cannot embed record " + type.getName() + ": its canonical constructor is not accessible from "
                    + host.lookupClass().getName());
        }
        try {
            return elementsOrNull(components(record), host);
        } catch (IllegalStateException e) {
            return Optional.of("cannot embed record " + type.getName() + ": " + e.getMessage());
        }
    }

    private static Optional<String> arrayProblem(Object array, MethodHandles.Lookup host) {
        var component = array.getClass().getComponentType();
        while (component.isArray()) {
            component = component.getComponentType();
        }
        if (component.isPrimitive()) {
            return Optional.empty();
        }
        return inaccessible(component, host).or(() -> elementsOrNull(
                IntStream.range(0, Array.getLength(array)).mapToObj(index -> Array.get(array, index)).toList(), host));
    }

    /** Elements of an array or a record: {@code null} is fine there. */
    private static Optional<String> elementsOrNull(Collection<?> elements, MethodHandles.Lookup host) {
        return elements.stream().map(element -> problemWith(element, host)).flatMap(Optional::stream).findFirst();
    }

    private static Optional<String> elementsProblem(Collection<?> elements, MethodHandles.Lookup host) {
        if (elements.stream().anyMatch(element -> element == null)) {
            return Optional.of("cannot embed a collection holding null: immutable collections reject it");
        }
        return elementsOrNull(elements, host);
    }

    private static Optional<String> keysProblem(Collection<?> keys, MethodHandles.Lookup host) {
        return keys.stream()
                .filter(key -> key != null && !isScalar(key))
                .findFirst()
                .map(key -> "set elements and map keys must be " + KEYS + ", found: "
                        + key.getClass().getName());
    }

    /** Code in {@code host} must be able to name {@code type}, or loading the value fails at runtime. */
    private static Optional<String> inaccessible(Class<?> type, MethodHandles.Lookup host) {
        try {
            host.accessClass(type);
            return Optional.empty();
        } catch (IllegalAccessException e) {
            return Optional.of("cannot embed a value of " + type.getName() + ", which " + host.lookupClass().getName()
                    + " cannot access");
        }
    }
}
