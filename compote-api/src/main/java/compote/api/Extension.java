package compote.api;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Repeatable;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Declares a Compote extension used to compile the annotated module, as the Maven coordinates
 * {@code group:artifact:version} of a module that provides {@link compote.api.spi.CompoteExtension}.
 *
 * <p>The extension and its dependencies are loaded into Compote, never put on the module path
 * of the project: the project declares the extension's annotations with {@link Dependency} and
 * requires them, usually with {@code requires static}. Extensions shipped with Compote need no
 * declaration: requiring their annotation module activates them.
 *
 * <p>Like {@link Dependency}, the value must be a string literal.
 */
@Documented
@Retention(RetentionPolicy.CLASS)
@Target(ElementType.MODULE)
@Repeatable(Extension.List.class)
public @interface Extension {

    /** Maven coordinates, as {@code group:artifact:version}. */
    String value();

    /** Container for repeated {@link Extension} annotations. */
    @Documented
    @Retention(RetentionPolicy.CLASS)
    @Target(ElementType.MODULE)
    @interface List {
        Extension[] value();
    }
}
