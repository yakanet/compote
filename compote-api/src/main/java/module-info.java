/**
 * Annotations read by Compote from a project's {@code module-info.java}.
 * Projects use it with {@code requires static compote.api}: it is needed at compile time only.
 */
module compote.api {
    exports compote.api;
}
