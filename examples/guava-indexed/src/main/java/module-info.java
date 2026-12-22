import compote.api.Dependency;
import compote.api.TestDependency;

/**
 * A small command line tool: Guava as a dependency, commands discovered at compile time with
 * {@code @Indexed}, a table computed at build time with {@code @Comptime}, and tests compiled into
 * the module.
 */
@Dependency("com.google.guava:guava:33.5.0-jre")
@TestDependency("org.junit.jupiter:junit-jupiter:6.1.3")
module demo.tools {
    requires static compote.api;
    requires static compote.indexed;
    requires com.google.common;
}
