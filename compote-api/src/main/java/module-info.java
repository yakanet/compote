/**
 * Annotations read by Compote from a project's {@code module-info.java}, and the service
 * interface of extensions ({@code compote.api.spi}).
 * Projects use it with {@code requires static compote.api}: it is needed at compile time only.
 */
module compote.api {
    requires java.compiler;
    requires jdk.compiler;

    exports compote.api;
    exports compote.api.spi;
}
