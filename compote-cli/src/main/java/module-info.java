/**
 * The compote command line.
 */
@compote.api.TestDependency("org.junit.jupiter:junit-jupiter:6.1.3")
@compote.api.TestDependency("java.xml")
module compote.cli {
    requires static compote.api;
    requires compote.core;
}
