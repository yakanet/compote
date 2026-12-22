package compote.intellij.run;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import org.junit.jupiter.api.Test;

class CompoteRunConfigurationTest {

    @Test
    void namesAConfigurationAfterItsCommandAndModule() {
        assertEquals("Compote test", CompoteRunConfiguration.name("test", ""));
        assertEquals("Compote run demo.app", CompoteRunConfiguration.name("run", "demo.app"));
    }

    @Test
    void passesNoOptionsByDefault() {
        assertEquals(List.of(), CompoteRunConfiguration.options("", ""));
    }

    @Test
    void passesTheModuleAndTheProgramArguments() {
        assertEquals(List.of("--module", "demo.app", "--", "access.log", "two words"),
                CompoteRunConfiguration.options("demo.app", "access.log \"two words\""));
    }
}
