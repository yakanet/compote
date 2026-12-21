/**
 * Compote's engine: reads a project's module-info.java, resolves its dependencies, then drives
 * javac in-process. Depends on the JDK only.
 */
module compote.core {
    requires compote.api;
    requires java.compiler;
    requires java.net.http;
    requires java.xml;
    requires jdk.compiler;

    exports compote.core;
    // The module configuration, for Compote's own modules only.
    exports compote.core.config to compote.cli;

    uses compote.api.spi.CompoteExtension;
}
