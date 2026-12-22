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
 * and arrays of those. The computation runs in a separate JVM, with the module's runtime module
 * path, and must be deterministic for builds to be reproducible.
 */
@Documented
@Retention(RetentionPolicy.CLASS)
@Target({ElementType.METHOD, ElementType.FIELD})
public @interface Comptime {
}
