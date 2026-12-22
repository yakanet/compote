package demo.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

import com.google.common.math.IntMath;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Runs inside the module: it calls the package-private {@code table()}, whose body the build
 * replaced by the value computed at build time.
 */
class PrimesTest {

    @Test
    void holdsTheFirstPrimesInOrder() {
        assertEquals("2 3 5 7 11", new Primes().run(List.of("5")));
        assertEquals(10_000, Primes.table().length);
        assertEquals(104_729, Primes.table()[9_999]);
    }

    @Test
    void holdsOnlyPrimes() {
        assertEquals(true, Arrays.stream(Primes.table()).allMatch(IntMath::isPrime));
    }

    @Test
    void returnsTheSameTableEachTime() {
        assertSame(Primes.table(), Primes.table());
    }
}
