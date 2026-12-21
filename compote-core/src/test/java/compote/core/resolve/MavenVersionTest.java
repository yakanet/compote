package compote.core.resolve;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

class MavenVersionTest {

    private static void assertOrder(String... versions) {
        for (int i = 0; i + 1 < versions.length; i++) {
            MavenVersion lower = MavenVersion.of(versions[i]);
            MavenVersion higher = MavenVersion.of(versions[i + 1]);
            assertTrue(lower.compareTo(higher) < 0, versions[i] + " < " + versions[i + 1]);
            assertTrue(higher.compareTo(lower) > 0, versions[i + 1] + " > " + versions[i]);
        }
    }

    private static void assertSame(String left, String right) {
        assertEquals(0, MavenVersion.of(left).compareTo(MavenVersion.of(right)), left + " = " + right);
        assertEquals(MavenVersion.of(left), MavenVersion.of(right));
    }

    @Test
    void ordersQualifiersLikeMaven() {
        assertOrder("1.0-alpha-1", "1.0-alpha-2", "1.0-beta", "1.0-milestone-1", "1.0-rc1", "1.0-SNAPSHOT", "1.0",
                "1.0-sp", "1.0.1");
        assertOrder("1.0-a1", "1.0-b1", "1.0-m1", "1.0-cr1");
        assertOrder("1.0-rc1", "1.0-rc2", "1.0-rc10");
    }

    @Test
    void comparesNumbersAsNumbers() {
        assertOrder("1.9", "1.10", "1.11.0", "2", "10");
        assertOrder("32.1.3-jre", "33.0.0-android", "33.0.0-jre", "9999.0-empty-to-avoid-conflict-with-guava");
        assertOrder("2.15.2", "2.16.0");
    }

    @Test
    void treatsTrailingZerosAndReleaseQualifiersAsEqual() {
        assertSame("1", "1.0");
        assertSame("1.0", "1.0.0");
        assertSame("1.0", "1.0-ga");
        assertSame("1.0", "1.0-final");
        assertSame("1.0-cr1", "1.0-rc1");
        assertSame("1.0-RC1", "1.0-rc1");
    }

    @Test
    void picksHighest() {
        String highest = List.of("1.2", "1.10", "1.9.9", "1.10-rc1").stream()
                .max((a, b) -> MavenVersion.of(a).compareTo(MavenVersion.of(b)))
                .orElseThrow();
        assertEquals("1.10", highest);
    }
}
