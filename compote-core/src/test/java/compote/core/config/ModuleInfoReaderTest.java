package compote.core.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import compote.core.BuildException;
import compote.core.Problem;
import compote.core.TestProject;
import compote.core.config.ModuleConfig.Declaration;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ModuleInfoReaderTest {

    @TempDir
    Path dir;

    private ModuleConfig read(String moduleInfo) {
        var project = new TestProject(dir).moduleInfo(moduleInfo);
        return new ModuleInfoReader().read(project.moduleInfoPath());
    }

    private BuildException readFailure(String moduleInfo) {
        return assertThrows(BuildException.class, () -> read(moduleInfo));
    }

    private static List<String> coordinates(ModuleConfig config) {
        return coordinates(config.dependencies());
    }

    private static List<String> coordinates(List<Declaration> declarations) {
        return declarations.stream().map(declaration -> declaration.coordinates().toString()).toList();
    }

    @Test
    void readsNameRequiresAndDependencies() {
        var config = read("""
                import compote.api.Dependency;

                @Dependency("com.google.guava:guava:33.0.0-jre")
                @Dependency(value = "org.slf4j:slf4j-api:2.0.16")
                module demo.app {
                    requires static compote.api;
                    requires transitive com.google.common;
                    exports demo;
                }
                """);

        assertEquals("demo.app", config.name());
        assertEquals(List.of("com.google.guava:guava:33.0.0-jre", "org.slf4j:slf4j-api:2.0.16"), coordinates(config));
        assertEquals(3, config.dependencies().getFirst().location().line());
        var api = config.requires().get(0);
        var guava = config.requires().get(1);
        assertEquals("compote.api", api.moduleName());
        assertTrue(api.isStatic());
        assertEquals("com.google.common", guava.moduleName());
        assertTrue(guava.isTransitive());
        assertEquals(7, guava.location().line());
    }

    @Test
    void readsContainerFullyQualifiedAndOnDemandForms() {
        assertEquals(List.of("a:b:1", "c:d:2"), coordinates(read("""
                import compote.api.Dependency;
                @Dependency.List({@Dependency("a:b:1"), @Dependency("c:d:2")})
                module demo.app { }
                """)));
        assertEquals(List.of("a:b:1"), coordinates(read("""
                @compote.api.Dependency("a:b:1")
                module demo.app { }
                """)));
        assertEquals(List.of("a:b:1"), coordinates(read("""
                import compote.api.*;
                @Dependency("a:b:1")
                module demo.app { }
                """)));
    }

    @Test
    void acceptsTextBlockLiteral() {
        assertEquals(List.of("a:b:1"), coordinates(read("""
                import compote.api.Dependency;
                @Dependency(\"""
                    a:b:1\""")
                module demo.app { }
                """)));
    }

    @Test
    void ignoresAnnotationsFromOtherPackages() {
        var config = read("""
                import other.Dependency;
                @Deprecated
                @Dependency("not:ours:1")
                module demo.app { }
                """);
        assertEquals(List.of(), config.dependencies());
    }

    @Test
    void rejectsNonLiteralValuesWithLineOfEachOne() {
        var failure = readFailure("""
                import compote.api.Dependency;

                @Dependency(Versions.GUAVA)
                @Dependency("com.google.guava:guava:" + "33.0.0-jre")
                @Dependency(("x:y:" + 2))
                @Dependency(String.valueOf("a:b:1"))
                module demo.app { }
                """);

        var problems = failure.problems();
        assertEquals(List.of(3L, 4L, 5L, 6L), problems.stream().map(p -> p.location().line()).toList());
        assertTrue(problems.stream().allMatch(Problem::isError));
        assertTrue(problems.get(0).message().contains("single string literal, found: Versions.GUAVA"),
                problems.get(0).message());
        assertTrue(problems.get(1).message().contains("found: \"com.google.guava:guava:\" + \"33.0.0-jre\""),
                problems.get(1).message());
        assertTrue(problems.get(0).location().file().endsWith("src/main/java/module-info.java"));
    }

    @Test
    void readsExtensionsApartFromDependencies() {
        var config = read("""
                import compote.api.Dependency;
                import compote.api.Extension;

                @Dependency("org.example:annotations:1")
                @Extension("org.example:processor:1")
                @Extension.List({@Extension("org.example:linter:2")})
                module demo.app { }
                """);

        assertEquals(List.of("org.example:annotations:1"), coordinates(config));
        assertEquals(List.of("org.example:processor:1", "org.example:linter:2"),
                coordinates(config.extensions()));
        assertEquals(5, config.extensions().getFirst().location().line());
    }

    @Test
    void rejectsMalformedCoordinatesUnsupportedVersionsAndDuplicates() {
        var failure = readFailure("""
                import compote.api.Dependency;
                import compote.api.Extension;

                @Dependency("guava")
                @Dependency("org.example:ranged:[1,2)")
                @Extension("org.example:snapshot:1-SNAPSHOT")
                @Dependency("org.example:twice:1")
                @Extension("org.example:twice:2")
                module demo.app { }
                """);

        var problems = failure.problems();
        assertEquals(List.of(4L, 5L, 6L, 8L), problems.stream().map(p -> p.location().line()).toList());
        assertEquals(List.of(
                        "expected group:artifact:version, found: guava",
                        "version ranges are not supported: [1,2)",
                        "SNAPSHOT versions are not supported: 1-SNAPSHOT",
                        "org.example:twice is already declared on line 7"),
                problems.stream().map(Problem::message).toList());
    }

    @Test
    void rejectsMissingOrUnknownElement() {
        var failure = readFailure("""
                import compote.api.Dependency;
                @Dependency
                @Dependency(version = "1")
                module demo.app { }
                """);
        assertEquals(List.of(2L, 3L), failure.problems().stream().map(p -> p.location().line()).toList());
    }

    @Test
    void reportsSyntaxErrorWithLine() {
        var failure = readFailure("""
                module demo.app {
                    requires
                }
                """);
        var problem = failure.problems().getFirst();
        assertEquals(2, problem.location().line());
        assertTrue(problem.location().file().endsWith("module-info.java"));
    }

    @Test
    void reportsFileWithoutModuleDeclaration() {
        var failure = readFailure("""
                import java.util.List;
                """);
        assertTrue(failure.problems().getFirst().message().contains("no module declaration"));
    }

    @Test
    void reportsMissingFile() {
        var failure = assertThrows(BuildException.class,
                () -> new ModuleInfoReader().read(dir.resolve("src/main/java/module-info.java")));
        var problem = failure.problems().getFirst();
        assertTrue(problem.message().contains("module descriptor not found"), problem.message());
        assertTrue(problem.location().file().endsWith("src/main/java/module-info.java"));
    }

    @Test
    void readsTheMainClass() {
        var config = read("""
                import compote.api.MainClass;

                @MainClass("demo.Outer$Inner")
                module demo.app { }
                """);

        assertEquals("demo.Outer$Inner", config.mainClass().orElseThrow().binaryName());
        assertEquals(3, config.mainClass().orElseThrow().location().line());
        assertTrue(read("module demo.app { }").mainClass().isEmpty());
    }

    @Test
    void rejectsAMainClassThatIsNotOneLiteralName() {
        var failure = readFailure("""
                import compote.api.MainClass;

                @MainClass("demo." + "App")
                @MainClass("demo.App")
                @compote.api.MainClass("not a name")
                module demo.app { }
                """);

        assertEquals(List.of(
                "@MainClass value must be a single string literal, found: \"demo.\" + \"App\"",
                "@MainClass value must be the binary name of a class, found: not a name"),
                failure.problems().stream().map(Problem::message).toList());
    }

    @Test
    void rejectsASecondMainClass() {
        var failure = readFailure("""
                import compote.api.MainClass;

                @MainClass("demo.App")
                @MainClass("demo.Other")
                module demo.app { }
                """);

        assertEquals("@MainClass is already declared on line 3", failure.problems().getFirst().message());
        assertEquals(4, failure.problems().getFirst().location().line());
    }
}
