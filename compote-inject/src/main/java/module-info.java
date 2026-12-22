/**
 * Dependency injection computed at compile time, shipped with Compote and active in every module
 * that requires {@code jakarta.inject}: a processor resolves the beans of the module in javac and
 * writes the container as bytecode. The annotations are read by name: this module does not need
 * jakarta.inject itself.
 */
module compote.inject {
    requires compote.api;
    requires java.compiler;
    requires jdk.compiler;

    provides compote.api.spi.CompoteExtension with compote.inject.InjectExtension;
}
