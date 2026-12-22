package compote.cli;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class MainTest {

    @TempDir
    Path dir;

    private final ByteArrayOutputStream out = new ByteArrayOutputStream();
    private final ByteArrayOutputStream err = new ByteArrayOutputStream();

    private int run(String... args) {
        var main = new Main(
                new PrintStream(out, true, StandardCharsets.UTF_8),
                new PrintStream(err, true, StandardCharsets.UTF_8),
                dir);
        return main.run(args);
    }

    private String out() {
        return out.toString(StandardCharsets.UTF_8);
    }

    private String err() {
        return err.toString(StandardCharsets.UTF_8);
    }

    private void write(String relativePath, String content) throws IOException {
        var file = dir.resolve(relativePath);
        Files.createDirectories(file.getParent());
        Files.writeString(file, content);
    }

    @Test
    void compilesProject() throws IOException {
        write("app/src/main/java/module-info.java", "module demo.app { }\n");
        write("app/src/main/java/demo/Main.java", "package demo; public class Main { }\n");

        var exit = run("compile", "-C", "app");

        assertEquals(Main.OK, exit, err());
        assertEquals("compiled demo.app: 2 source files -> app/build/classes\n", out());
        assertTrue(Files.isRegularFile(dir.resolve("app/build/classes/demo/Main.class")));
    }

    @Test
    void packagesProject() throws IOException {
        write("src/main/java/module-info.java", "module demo.app { }\n");
        write("src/main/java/demo/Main.java", "package demo; public class Main { }\n");

        var exit = run("package");

        assertEquals(Main.OK, exit, err());
        assertEquals("compiled demo.app: 2 source files -> build/classes\npackaged demo.app -> build/demo.app.jar\n", out());
        assertTrue(Files.isRegularFile(dir.resolve("build/demo.app.jar")));
    }

    @Test
    void compilesTheTestsWithoutRunningThem() throws IOException {
        write("src/main/java/module-info.java", "module demo.app { }\n");
        write("src/main/java/demo/Main.java", "package demo; public class Main { }\n");

        var exit = run("compile", "--tests");

        assertEquals(Main.OK, exit, err());
        assertEquals("no tests: no module has src/test/java\n", out());
        assertTrue(Files.isRegularFile(dir.resolve("build/classes/demo/Main.class")));
    }

    @Test
    void rejectsTestsOutsideCompile() {
        assertEquals(Main.USAGE_ERROR, run("run", "--tests"));
        assertTrue(err().contains("--tests is only for compile"), err());
    }

    @Test
    void testsNothingWithoutTestSources() throws IOException {
        write("src/main/java/module-info.java", "module demo.app { }\n");

        var exit = run("test");

        assertEquals(Main.OK, exit, err());
        assertEquals("no tests: no module has src/test/java\n", out());
    }

    @Test
    void runsProjectAndReturnsTheProgramExitCode() throws IOException {
        write("src/main/java/module-info.java", "module demo.app { }\n");
        write("src/main/java/demo/Main.java", """
                package demo;

                public class Main {
                    public static void main(String[] args) {
                        System.exit(Integer.parseInt(args[0]) + args.length);
                    }
                }
                """);

        var exit = run("run", "--", "40", "--", "-C");

        assertEquals(43, exit, err());
    }

    @Test
    void rejectsProgramArgumentsOutsideRun() {
        assertEquals(Main.USAGE_ERROR, run("compile", "--", "a"));
        assertTrue(err().contains("program arguments are only for run"), err());
    }

    @Test
    void reportsMissingModuleInfoWithItsPath() {
        var exit = run("compile");

        assertEquals(Main.BUILD_FAILED, exit);
        assertTrue(err().startsWith("src/main/java/module-info.java: error: module descriptor not found"), err());
        assertTrue(err().endsWith("build failed: 1 error(s)\n"), err());
    }

    @Test
    void reportsCompilationErrorWithFileAndLine() throws IOException {
        write("src/main/java/module-info.java", "module demo.app { }\n");
        write("src/main/java/demo/Main.java", "package demo;\n\npublic class Main {\n    int x = 1\n}\n");

        var exit = run("compile");

        assertEquals(Main.BUILD_FAILED, exit);
        assertTrue(err().startsWith("src/main/java/demo/Main.java:4: error: ';' expected"), err());
        assertTrue(err().endsWith("build failed: 1 error(s)\n"), err());
    }

    /** compote.api, which every module is compiled against, is a jar or a directory depending on how Compote runs. */
    @Test
    void printsTheProjectModelAsJson() throws IOException {
        write("lib/src/main/java/module-info.java", "module demo.lib { exports demo.lib; }\n");
        write("app/src/main/java/module-info.java", "module demo.app { requires demo.lib; }\n");

        assertEquals(Main.OK, run("model"));
        assertEquals("""
                {
                  "version": 2,
                  "root": "ROOT",
                  "modules": [
                    {
                      "name": "demo.lib",
                      "root": "ROOT/lib",
                      "mainJava": "ROOT/lib/src/main/java",
                      "mainResources": "ROOT/lib/src/main/resources",
                      "testJava": "ROOT/lib/src/test/java",
                      "testResources": "ROOT/lib/src/test/resources",
                      "buildDir": "ROOT/lib/build",
                      "classes": "ROOT/lib/build/classes",
                      "testClasses": "ROOT/lib/build/test-classes",
                      "generatedSources": "ROOT/lib/build/generated-sources",
                      "projectModules": [],
                      "testProjectModules": [],
                      "libraries": [
                        {
                          "module": "compote.api",
                          "path": "COMPOTE_API",
                          "origin": "compote",
                          "main": [
                            "compile"
                          ],
                          "test": []
                        }
                      ]
                    },
                    {
                      "name": "demo.app",
                      "root": "ROOT/app",
                      "mainJava": "ROOT/app/src/main/java",
                      "mainResources": "ROOT/app/src/main/resources",
                      "testJava": "ROOT/app/src/test/java",
                      "testResources": "ROOT/app/src/test/resources",
                      "buildDir": "ROOT/app/build",
                      "classes": "ROOT/app/build/classes",
                      "testClasses": "ROOT/app/build/test-classes",
                      "generatedSources": "ROOT/app/build/generated-sources",
                      "projectModules": [
                        "demo.lib"
                      ],
                      "testProjectModules": [],
                      "libraries": [
                        {
                          "module": "compote.api",
                          "path": "COMPOTE_API",
                          "origin": "compote",
                          "main": [
                            "compile"
                          ],
                          "test": []
                        }
                      ]
                    }
                  ],
                  "problems": []
                }
                """, out().replace(dir.toString(), "ROOT")
                        .replaceAll("\"path\": \"[^\"]*compote-api[^\"]*\"", "\"path\": \"COMPOTE_API\""));
    }

    @Test
    void rejectsUnknownCommandAndMissingCommand() {
        assertEquals(Main.USAGE_ERROR, run("deploy"));
        assertTrue(err().contains("unknown command: deploy"), err());
        assertEquals(Main.USAGE_ERROR, run());
        assertEquals(Main.USAGE_ERROR, run("compile", "--project"));
    }

    @Test
    void printsHelp() {
        assertEquals(Main.OK, run("--help"));
        assertTrue(out().startsWith("usage: compote <command>"), out());
    }
}
