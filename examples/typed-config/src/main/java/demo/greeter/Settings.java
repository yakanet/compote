package demo.greeter;

import compote.api.Comptime;
import jakarta.inject.Singleton;

/**
 * The settings of the server, one record component per key of {@code application.properties}:
 * {@code greeting.max-name-length} is {@code greeting().maxNameLength()}.
 */
public record Settings(Server server, Greeting greeting) {

    public record Server(int port, int backlog) {
    }

    public record Greeting(String template, int maxNameLength, Style style) {
    }

    public enum Style {
        PLAIN, SHOUT
    }

    /**
     * Runs while the module is built, reflection included: the class file holds the result, and
     * the container injects it. An exception thrown here fails the build with its message.
     */
    @Comptime
    @Singleton
    public static Settings load() {
        return Binder.bind(Settings.class, ConfigFile.read("demo/greeter/application.properties"));
    }
}
