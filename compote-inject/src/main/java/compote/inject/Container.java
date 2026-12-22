package compote.inject;

import java.util.List;
import java.util.SortedMap;
import java.util.TreeMap;

/**
 * The container generated for a module, as its lookups see it.
 *
 * @param className   the binary name of the generated class
 * @param beans       the binary names of the beans, by index
 * @param beansByType for each class or interface an unqualified bean is, the indexes of the beans
 *                    that are one; {@code get} answers the types with a single bean
 */
record Container(String className, List<String> beans, SortedMap<String, List<Integer>> beansByType) {

    /** The types {@code get} answers, each with the index of its single bean. */
    SortedMap<String, Integer> lookups() {
        var lookups = new TreeMap<String, Integer>();
        beansByType.forEach((type, indexes) -> {
            if (indexes.size() == 1) {
                lookups.put(type, indexes.getFirst());
            }
        });
        return lookups;
    }

    /** Why {@code get} has no bean for {@code type}, or null when it has one. */
    String missing(String type) {
        var indexes = beansByType.getOrDefault(type, List.of());
        if (indexes.isEmpty()) {
            return "no bean of type " + type + " without qualifier";
        }
        if (indexes.size() > 1) {
            return "several beans of type " + type + ": "
                    + String.join(", ", indexes.stream().map(beans::get).toList());
        }
        return null;
    }
}
