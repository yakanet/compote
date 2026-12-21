/**
 * Annotations of the example extension shipped with Compote. A module that
 * {@code requires static compote.indexed} gets, at compile time, a class listing its
 * {@code @Indexed} classes; the work is done by {@code compote.indexed.processor}.
 */
module compote.indexed {
    exports compote.indexed;
}
