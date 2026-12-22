import compote.api.TestDependency;

/**
 * A compiler extension written in the project: it checks, while javac compiles a module, the
 * regular expressions that module passes as constants to {@code Pattern} and {@code String}.
 * Modules use it with {@code @Extension("demo.checks")}; it never reaches their module path.
 */
@TestDependency("org.junit.jupiter:junit-jupiter:6.1.3")
module demo.checks {
    requires compote.api;
    requires jdk.compiler;

    provides compote.api.spi.CompoteExtension with demo.checks.RegexExtension;
}
