package compote.core;

/**
 * The tests of one module, compiled and ready to run.
 *
 * @param moduleName the module tested
 * @param command    runs the tests in a JVM of their own, through JUnit's console launcher; its
 *                   exit code is 0 when every test passed
 */
public record TestRun(String moduleName, RunCommand command) {
}
