package demo.greeter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

/** What the build reports for a wrong file: the same code runs in the build, through {@code Settings.load()}. */
class BinderTest {

    private static final String VALID = """
            server.port=8080
            server.backlog=0
            greeting.template=Hi %s
            greeting.max-name-length=5
            greeting.style=SHOUT
            """;

    private static String problem(String text) {
        return assertThrows(ConfigException.class,
                () -> Binder.bind(Settings.class, ConfigFile.parse("app.properties", text))).getMessage();
    }

    @Test
    void bindsNestedRecordsAndEnumsInAnyCase() {
        var settings = Binder.bind(Settings.class, ConfigFile.parse("app.properties", VALID));

        assertEquals(new Settings.Greeting("Hi %s", 5, Settings.Style.SHOUT), settings.greeting());
    }

    @Test
    void reportsAValueOfTheWrongTypeAtItsLine() {
        assertEquals("app.properties:1: server.port: \"eighty\" is not an integer",
                problem(VALID.replace("8080", "eighty")));
        assertEquals("app.properties:5: greeting.style: \"loud\" is not one of plain, shout",
                problem(VALID.replace("SHOUT", "loud")));
    }

    @Test
    void reportsAMissingKey() {
        assertEquals("app.properties: missing key server.backlog", problem(VALID.replace("server.backlog=0\n", "")));
    }

    @Test
    void reportsAnUnknownKeyAtItsLine() {
        assertEquals("app.properties:6: unknown key greeting.colour", problem(VALID + "greeting.colour=blue\n"));
    }

    @Test
    void reportsATypoAsAKeyMissingAndAKeyUnknown() {
        assertEquals("app.properties: missing key greeting.style; app.properties:5: unknown key greeting.styel",
                problem(VALID.replace("greeting.style", "greeting.styel")));
    }

    @Test
    void reportsAKeySetTwice() {
        assertEquals("app.properties:6: server.port is already set at line 1", problem(VALID + "server.port=9090\n"));
    }
}
