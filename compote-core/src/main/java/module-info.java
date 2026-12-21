/**
 * Compote's engine: reads a project's module-info.java, then drives javac in-process.
 */
module compote.core {
    requires compote.api;
    requires java.compiler;
    requires jdk.compiler;

    exports compote.core;
}
