package demo.greeter;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/** The settings computed at build time, and the bean given them. */
class SettingsTest {

    @Test
    void holdsTheValuesOfTheFile() {
        assertEquals(new Settings(new Settings.Server(8080, 0),
                new Settings.Greeting("Hello, %s!", 20, Settings.Style.PLAIN)), Settings.load());
    }

    @Test
    void injectsThemIntoTheGreeter() {
        var greeter = Beans.get(Greeter.class);
        assertEquals("Hello, Ada!", greeter.greet("Ada"));
        assertEquals("Hello, Wolfeschlegelsteinha!", greeter.greet("Wolfeschlegelsteinhausenberger"));
    }
}
