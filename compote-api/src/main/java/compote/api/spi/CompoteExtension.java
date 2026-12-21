package compote.api.spi;

/**
 * A Compote extension: code that runs inside javac while a module compiles, as annotation
 * processors and task listeners, so that the project needs no reflection or scanning at runtime.
 *
 * <p>An extension is a module that {@code provides compote.api.spi.CompoteExtension}. Its
 * annotations live in a separate module, the one projects require: the extension's own
 * dependencies are loaded into Compote and never reach the module path of the project.
 */
public interface CompoteExtension {

    /**
     * The module holding the annotations this extension acts on, which projects require, usually
     * with {@code requires static}. An extension shipped with Compote is active in every module
     * that requires it; any other extension is active where {@code @Extension} declares it.
     */
    String annotationModule();

    /**
     * Installs the extension in the javac task compiling one module, before it runs. Called once
     * per compilation; keep no state between two compilations.
     */
    void install(Compilation compilation);
}
