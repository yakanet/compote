package compote.comptime.evaluator;

/**
 * A {@code @Comptime} member, named in problems: Compote knows where it is declared.
 *
 * @param holder the binary name of the declaring class
 * @param name   the method or field name
 */
record Member(String holder, String name) {
}
