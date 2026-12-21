/**
 * The extension behind {@code compote.indexed}, loaded into Compote: generates the index of
 * {@code @Indexed} classes and checks them.
 */
module compote.indexed.processor {
    requires compote.api;
    requires compote.indexed;
    requires java.compiler;
    requires jdk.compiler;

    provides compote.api.spi.CompoteExtension with compote.indexed.processor.IndexedExtension;
}
