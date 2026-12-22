/**
 * {@code @Comptime}, shipped with Compote and active in every module that requires compote.api.
 * {@code compote.comptime} checks declarations while javac runs; {@code compote.comptime.evaluator}
 * runs afterwards in a separate JVM, from the class path, evaluates them and rewrites the class
 * files.
 */
module compote.comptime {
    requires compote.api;
    requires java.compiler;
    requires jdk.compiler;

    provides compote.api.spi.CompoteExtension with compote.comptime.ComptimeExtension;
}
