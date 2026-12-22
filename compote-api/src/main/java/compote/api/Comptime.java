package compote.api;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Computes a value when the module is built, and embeds it in the class file: at runtime, the
 * computation is gone and the value is returned as is.
 *
 * <p>Two forms are accepted:
 * <ul>
 *   <li>a static method without parameters: its body is replaced by the value it returned at
 *       build time;</li>
 *   <li>a {@code static final java.util.function.Supplier<T>} field initialized by a lambda, a
 *       reference to a static method without parameters, or an anonymous class: the body of
 *       {@code get} is replaced the same way.</li>
 * </ul>
 *
 * <p>The value is computed once and the same instance is returned by every call, arrays
 * included: a caller that modifies a returned array modifies it for everyone. Compiled by javac
 * alone, without Compote, the code stays correct and computes the value at each call.
 *
 * <p>Supported values: primitives and their boxes, {@code String}, {@code Class}, enum constants,
 * records of those, and arrays, {@code List}s, {@code Set}s and {@code Map}s of those; set
 * elements and map keys are boxes, {@code String}, {@code Class} or enum constants. Collections
 * are embedded as immutable ones ({@code List.of}, {@code Set.of}, {@code Map.ofEntries}), which
 * reject {@code null}. The class declaring the value must be able to access every class it holds,
 * as its own code would. Values may be of any size, but a class file holds at most 65535
 * constants: the distinct strings, classes and numbers of all the values of a class must fit, about
 * 32000 distinct strings. Primitive arrays other than {@code boolean[]} take a few constants only.
 *
 * <p>The computation runs in a separate JVM, with the module's runtime module path, and must be
 * deterministic for builds to be reproducible.
 */
@Documented
@Retention(RetentionPolicy.CLASS)
@Target({ElementType.METHOD, ElementType.FIELD})
public @interface Comptime {
}
