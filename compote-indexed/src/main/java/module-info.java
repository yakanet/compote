/**
 * Example extension shipped with Compote. A module that {@code requires static compote.indexed}
 * gets, at compile time, a class listing its {@code @Indexed} classes.
 */
module compote.indexed {
    requires java.compiler;
    requires jdk.compiler;

    exports compote.indexed;

    provides javax.annotation.processing.Processor with compote.indexed.IndexedProcessor;
}
