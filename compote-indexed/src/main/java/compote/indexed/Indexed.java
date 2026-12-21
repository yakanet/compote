package compote.indexed;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Lists the annotated class in the index generated for its module: the class
 * {@code <module name>.IndexedClasses}, whose {@code classes()} method returns every indexed
 * class as a class literal, sorted by name. No reflection and no classpath scanning happen at
 * runtime.
 *
 * <p>Indexed classes must be public and concrete; nested ones must be static members of public
 * classes.
 */
@Documented
@Retention(RetentionPolicy.CLASS)
@Target(ElementType.TYPE)
public @interface Indexed {
}
