import compote.api.Extension;
import compote.api.TestDependency;

/**
 * Summarizes web server access logs. Its regular expressions are checked while it compiles, by
 * {@code demo.checks}, an extension written in this project and built first.
 */
@Extension("demo.checks")
@TestDependency("org.junit.jupiter:junit-jupiter:6.1.3")
module demo.logs {
    requires static compote.api;
}
