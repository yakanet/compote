package compote.api;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Repeatable;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Declares a Maven dependency of the annotated module's tests only, as
 * {@code group:artifact:version}, such as {@code org.junit.jupiter:junit-jupiter:6.1.3}. The tests
 * are compiled into the module itself, so they also see its own dependencies, with the versions
 * its build uses.
 *
 * <p>Like {@link Dependency}, the value must be a string literal.
 */
@Documented
@Retention(RetentionPolicy.CLASS)
@Target(ElementType.MODULE)
@Repeatable(TestDependency.List.class)
public @interface TestDependency {

    /** Maven coordinates, as {@code group:artifact:version}. */
    String value();

    /** Container for repeated {@link TestDependency} annotations. */
    @Documented
    @Retention(RetentionPolicy.CLASS)
    @Target(ElementType.MODULE)
    @interface List {
        TestDependency[] value();
    }
}
