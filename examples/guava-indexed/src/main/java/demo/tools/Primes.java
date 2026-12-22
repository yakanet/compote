package demo.tools;

import com.google.common.math.IntMath;
import com.google.common.primitives.Ints;
import compote.api.Comptime;
import compote.indexed.Indexed;
import java.util.Arrays;
import java.util.List;
import java.util.stream.IntStream;

/**
 * {@code primes 10} prints the first ten primes. The table is computed with Guava while the
 * module is built, and the class file only holds the result: no prime test runs at runtime.
 */
@Indexed
public class Primes implements Command {

    private static final int COUNT = 10_000;

    @Comptime
    static int[] table() {
        return IntStream.iterate(2, candidate -> candidate + 1).filter(IntMath::isPrime).limit(COUNT).toArray();
    }

    @Override
    public String name() {
        return "primes";
    }

    @Override
    public String run(List<String> arguments) {
        return Ints.join(" ", Arrays.copyOf(table(), Math.min(COUNT, count(arguments))));
    }

    private static int count(List<String> arguments) {
        if (arguments.isEmpty()) {
            return 10;
        }
        return Integer.parseInt(arguments.getFirst());
    }
}
