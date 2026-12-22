import compote.api.Dependency;
import compote.api.TestDependency;

/**
 * A greeting server whose settings are read from {@code application.properties} and checked
 * while the module is built: a missing or unknown key, or a value of the wrong type, is a build
 * error naming the line of the file. At runtime the settings are a constant: no file is read.
 */
@Dependency("jakarta.inject:jakarta.inject-api:2.0.1")
@TestDependency("org.junit.jupiter:junit-jupiter:6.1.3")
module demo.greeter {
    requires static compote.api;
    requires jakarta.inject;
    requires jdk.httpserver;
}
