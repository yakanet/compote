package compote.comptime.evaluator;

/**
 * A method whose body becomes the value computed at build time.
 *
 * @param target where the value goes
 * @param value  the value, which may be {@code null}
 * @param member the {@code @Comptime} member to name in a problem
 */
record Swap(Target target, Object value, Member member) {

    /** A method of the module, by class binary name, name and descriptor. */
    record Target(String owner, String name, String descriptor) {
    }
}
