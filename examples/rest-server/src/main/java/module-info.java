import compote.api.Dependency;

/**
 * A REST server on Helidon SE: the HTTP services are found at compile time with
 * {@code @Indexed} and wired at compile time with jakarta.inject, and the catalog it serves is
 * parsed from a resource at build time with {@code @Comptime}, so that the server reads no file,
 * scans no class and reflects on none when it starts.
 */
@Dependency("io.helidon.webserver:helidon-webserver:4.5.8")
@Dependency("jakarta.inject:jakarta.inject-api:2.0.1")
module demo.rest {
    requires static compote.api;
    requires static compote.indexed;
    requires io.helidon.webserver;
    requires jakarta.inject;
}
