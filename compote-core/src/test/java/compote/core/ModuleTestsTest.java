package compote.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The tests of a module, compiled into the module itself and run with JUnit's console launcher. */
class ModuleTestsTest {

    private static final String MODULE_INFO = """
            @compote.api.TestDependency("org.junit.jupiter:junit-jupiter:6.1.3")
            module demo.app {
                requires static compote.api;
            }
            """;

    private static final String CALC = """
            package demo.app;

            class Calc {
                static int twice(int x) {
                    return 2 * x;
                }
            }
            """;

    @TempDir
    Path dir;

    private TestProject project(String test) {
        return new TestProject(dir)
                .moduleInfo(MODULE_INFO)
                .file("src/main/java/demo/app/Calc.java", CALC)
                .file("src/test/java/demo/app/CalcTest.java", test);
    }

    /** A package-private test of the package-private {@code Calc.twice(2)}, expecting {@code expected}. */
    private static String calcTest(int expected) {
        return """
                package demo.app;

                import static org.junit.jupiter.api.Assertions.assertEquals;

                import org.junit.jupiter.api.Test;

                class CalcTest {
                    @Test
                    void twice() {
                        assertEquals(%d, Calc.twice(2));
                    }
                }
                """.formatted(expected);
    }

    @Test
    void buildsNoTestsForAModuleWithoutTestSources() {
        new TestProject(dir).moduleInfo("module demo.app { }\n");

        assertEquals(List.of(), new ProjectBuild(dir).testAll());
    }

    @Test
    void reportsTestsWithoutATestEngine() {
        new TestProject(dir)
                .moduleInfo("module demo.app { }\n")
                .file("src/test/java/demo/app/CalcTest.java", "package demo.app; class CalcTest { }\n");

        var problem = assertThrows(BuildException.class, () -> new ProjectBuild(dir).testAll()).problems().getFirst();

        assertEquals(1, problem.location().line(), problem.toString());
        assertEquals("no JUnit test engine among the test dependencies of demo.app: declare one, such as"
                + " @TestDependency(\"org.junit.jupiter:junit-jupiter:6.1.3\")", problem.message());
    }

    @Test
    void reportsATestDependencyNamingNoModule() {
        new TestProject(dir).moduleInfo("""
                @compote.api.TestDependency("demo.nope")
                module demo.app {
                    requires static compote.api;
                }
                """);

        var problem = assertThrows(BuildException.class, () -> new ProjectBuild(dir).testAll()).problems().getFirst();

        assertEquals("no module demo.nope in this project; @TestDependency names a module of the project, or Maven"
                + " coordinates group:artifact:version", problem.message());
    }

    @Tag("network")
    @Test
    void runsTestsWithModulesOfTheProjectAndOfTheJdkTheModuleDoesNotRequire() {
        var root = dir.resolve("project");
        new TestProject(root)
                .file("app/src/main/java/module-info.java", """
                        @compote.api.TestDependency("org.junit.jupiter:junit-jupiter:6.1.3")
                        @compote.api.TestDependency("demo.fixtures")
                        @compote.api.TestDependency("java.xml")
                        module demo.app {
                            requires static compote.api;
                        }
                        """)
                .file("app/src/main/java/demo/app/Calc.java", CALC)
                .file("app/src/test/java/demo/app/CalcTest.java", """
                        package demo.app;

                        import static org.junit.jupiter.api.Assertions.assertEquals;

                        import org.junit.jupiter.api.Test;

                        class CalcTest {
                            @Test
                            void twiceTheFixture() throws Exception {
                                assertEquals(42, Calc.twice(demo.fixtures.Fixtures.HALF));
                                javax.xml.parsers.DocumentBuilderFactory.newInstance().newDocumentBuilder();
                            }
                        }
                        """)
                .file("fixtures/src/main/java/module-info.java", "module demo.fixtures { exports demo.fixtures; }\n")
                .file("fixtures/src/main/java/demo/fixtures/Fixtures.java", """
                        package demo.fixtures;

                        public final class Fixtures {
                            public static final int HALF = 21;
                        }
                        """);

        var tests = new ProjectBuild(root).testAll();

        assertEquals(List.of("demo.app"), tests.stream().map(TestRun::moduleName).toList());
        assertEquals(0, tests.getFirst().command().start());
    }

    @Tag("network")
    @Test
    void runsPackagePrivateTestsAgainstPackagePrivateCode() {
        var tests = new ProjectBuild(project(calcTest(4)).root()).testAll();

        assertEquals(List.of("demo.app"), tests.stream().map(TestRun::moduleName).toList());
        assertEquals(0, tests.getFirst().command().start());
    }

    @Tag("network")
    @Test
    void failsWhenATestFails() {
        var tests = new ProjectBuild(project(calcTest(5)).root()).testAll();

        assertEquals(1, tests.getFirst().command().start());
    }

    @Tag("network")
    @Test
    void reportsTestCompilationErrorsWithFileAndLine() {
        var build = new ProjectBuild(project("""
                package demo.app;

                class CalcTest {
                    int broken = Calc.thrice(2);
                }
                """).root());

        var problem = assertThrows(BuildException.class, build::testAll).problems().getFirst();

        assertEquals(dir.resolve("src/test/java/demo/app/CalcTest.java"), problem.location().file());
        assertEquals(4, problem.location().line());
        assertTrue(problem.message().contains("cannot find symbol"), problem.message());
    }
}
