/**
 * Compote's engine: reads a project's module-info.java, resolves its dependencies, then drives
 * javac in-process. Depends on the JDK only.
 *
 * <p>Its tests build projects with the extensions shipped with Compote, so they run with them.
 */
@compote.api.TestDependency("org.junit.jupiter:junit-jupiter:6.1.3")
@compote.api.TestDependency("compote.indexed.processor")
@compote.api.TestDependency("compote.comptime")
@compote.api.TestDependency("compote.inject")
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
