import compote.api.Dependency;

/**
 * A small command line tool: Guava as a dependency, commands discovered at compile time with
 * {@code @Indexed}, and a table computed at build time with {@code @Comptime}.
 */
@Dependency("com.google.guava:guava:33.5.0-jre")
module demo.tools {
    requires static compote.api;
    requires static compote.indexed;
    requires com.google.common;
}
