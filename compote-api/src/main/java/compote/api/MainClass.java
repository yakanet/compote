package compote.api;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Names the class that {@code compote run} starts and that the module's jar declares as its main
 * class, by its binary name ({@code demo.App}, {@code demo.Outer$Inner}). The class must have a
 * static main method, as the {@code java} launcher of JDK 25 accepts: {@code static void main(String[])}
 * or {@code static void main()}, not private.
 *
 * <p>Without it, the main class is the only class of the module with such a method, if there is
 * exactly one. Like {@link Dependency}, the value must be a string literal.
 */
@Documented
@Retention(RetentionPolicy.CLASS)
@Target(ElementType.MODULE)
public @interface MainClass {

    /** The binary name of the class. */
    String value();
}
