package demo.greeter;

import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import java.util.Locale;

/** Greets a name as the settings say, a bean given the settings computed at build time. */
@Singleton
public final class Greeter {

    private final Settings.Greeting greeting;

    @Inject
    public Greeter(Settings settings) {
        this.greeting = settings.greeting();
    }

    public String greet(String name) {
        var shortName = name.substring(0, Math.min(name.length(), greeting.maxNameLength()));
        var text = greeting.template().formatted(shortName);
        return switch (greeting.style()) {
            case PLAIN -> text;
            case SHOUT -> text.toUpperCase(Locale.ROOT);
        };
    }
}
