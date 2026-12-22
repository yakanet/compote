/**
 * The compote command line. Gson writes the JSON of {@code compote model}.
 */
@compote.api.Dependency("com.google.code.gson:gson:2.15.0")
@compote.api.TestDependency("org.junit.jupiter:junit-jupiter:6.1.3")
@compote.api.TestDependency("java.xml")
module compote.cli {
    requires static compote.api;
    requires compote.core;
    requires com.google.gson;
}
