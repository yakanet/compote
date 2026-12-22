import compote.api.Dependency;

/**
 * A REST server on Helidon SE: the HTTP services are found at compile time with
 * {@code @Indexed}, and the catalog it serves is parsed from a resource at build time with
 * {@code @Comptime}, so that the server reads no file and scans no class when it starts.
 */
@Dependency("io.helidon.webserver:helidon-webserver:4.5.8")
module demo.rest {
    requires static compote.api;
    requires static compote.indexed;
    requires io.helidon.webserver;
}
