package compote.core.resolve;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** Profiles are matched against the target release, 25. */
class ProfileActivationTest {

    @Test
    void matchesJdkConditions() {
        assertTrue(ProfileActivation.jdkMatches("25"));
        assertFalse(ProfileActivation.jdkMatches("1.8"));
        assertFalse(ProfileActivation.jdkMatches("11"));
        assertTrue(ProfileActivation.jdkMatches("!1.8"));
        assertTrue(ProfileActivation.jdkMatches("[11,)"));
        assertTrue(ProfileActivation.jdkMatches("[1.8,11),[17,)"));
        assertFalse(ProfileActivation.jdkMatches("[1.8,11)"));
        assertFalse(ProfileActivation.jdkMatches("(,25)"));
        assertTrue(ProfileActivation.jdkMatches("(,25]"));
        assertTrue(ProfileActivation.jdkMatches("[25]"));
    }
}
