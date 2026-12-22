package compote.api;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Repeatable;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Declares a dependency of the annotated module's tests only: Maven coordinates
 * {@code group:artifact:version}, such as {@code org.junit.jupiter:junit-jupiter:6.1.3}, or the
 * name of a module of the same project, or of a JDK module the module itself does not require.
 * The tests are compiled into the module itself, so they also see its own dependencies, with the
 * versions its build uses.
 *
 * <p>Like {@link Dependency}, the value must be a string literal.
 */
@Documented
@Retention(RetentionPolicy.CLASS)
@Target(ElementType.MODULE)
@Repeatable(TestDependency.List.class)
public @interface TestDependency {

    /** Maven coordinates, as {@code group:artifact:version}, or a module name. */
    String value();

    /** Container for repeated {@link TestDependency} annotations. */
    @Documented
    @Retention(RetentionPolicy.CLASS)
    @Target(ElementType.MODULE)
    @interface List {
        TestDependency[] value();
    }
}
