package compote.api;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Repeatable;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Declares a Maven dependency of the annotated module, as {@code group:artifact:version}.
 *
 * <p>Compote reads the value from the source of {@code module-info.java} without compiling it,
 * so the value must be a string literal: constants and concatenations are rejected.
 *
 * <p>The retention is {@code CLASS}: the declaration stays readable in {@code module-info.class}
 * and costs nothing at runtime, where {@code compote.api} is not needed.
 */
@Documented
@Retention(RetentionPolicy.CLASS)
@Target(ElementType.MODULE)
@Repeatable(Dependency.List.class)
public @interface Dependency {

    /** Maven coordinates, as {@code group:artifact:version}. */
    String value();

    /** Container for repeated {@link Dependency} annotations. */
    @Documented
    @Retention(RetentionPolicy.CLASS)
    @Target(ElementType.MODULE)
    @interface List {
        Dependency[] value();
    }
}
