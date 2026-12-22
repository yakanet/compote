package compote.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Extensions written in the project itself: a module of the project, declared with {@code @Extension}. */
class ProjectExtensionTest {

    /** Generates {@code <module>.BuildInfo}, which counts the classes of the module being compiled. */
    private static final String BUILD_INFO_EXTENSION = """
            package demo.ext;

            import compote.api.spi.Compilation;
            import compote.api.spi.CompoteExtension;
            import java.io.IOException;
            import java.io.UncheckedIOException;
            import java.util.Set;
            import javax.annotation.processing.AbstractProcessor;
            import javax.annotation.processing.RoundEnvironment;
            import javax.lang.model.SourceVersion;
            import javax.lang.model.element.TypeElement;
            import javax.lang.model.util.ElementFilter;

            public final class BuildInfo implements CompoteExtension {
                @Override
                public String annotationModule() {
                    return "demo.ext";
                }

                @Override
                public void install(Compilation compilation) {
                    var module = compilation.moduleName();
                    compilation.addProcessor(new AbstractProcessor() {
                        private boolean written;

                        @Override
                        public Set<String> getSupportedAnnotationTypes() {
                            return Set.of("*");
                        }

                        @Override
                        public SourceVersion getSupportedSourceVersion() {
                            return SourceVersion.latestSupported();
                        }

                        @Override
                        public boolean process(Set<? extends TypeElement> annotations, RoundEnvironment round) {
                            if (written || round.processingOver()) {
                                return false;
                            }
                            written = true;
                            var classes = ElementFilter.typesIn(round.getRootElements()).size();
                            try (var out = processingEnv.getFiler()
                                    .createSourceFile(module + "/" + module + ".BuildInfo").openWriter()) {
                                out.write("package " + module + "; public final class BuildInfo {"
                                        + " public static final String MODULE = \\"" + module + "\\";"
                                        + " public static final int CLASSES = " + classes + "; }");
                            } catch (IOException e) {
                                throw new UncheckedIOException(e);
                            }
                            return false;
                        }
                    });
                }
            }
            """;

    @TempDir
    Path dir;

    private static ProjectBuild build(TestProject project) {
        return new ProjectBuild(project.root());
    }

    private TestProject project(String appModuleInfo) {
        return new TestProject(dir.resolve("project"))
                .file("ext/src/main/java/module-info.java", """
                        module demo.ext {
                            requires compote.api;
                            requires java.compiler;
                            provides compote.api.spi.CompoteExtension with demo.ext.BuildInfo;
                        }
                        """)
                .file("ext/src/main/java/demo/ext/BuildInfo.java", BUILD_INFO_EXTENSION)
                .file("app/src/main/java/module-info.java", appModuleInfo)
                .file("app/src/main/java/demo/app/Main.java", """
                        package demo.app;

                        public class Main {
                            public static void main(String[] args) {
                                System.out.println(BuildInfo.MODULE + " has " + BuildInfo.CLASSES + " class");
                            }
                        }
                        """);
    }

    @Test
    void compilesTheExtensionModuleFirstThenRunsItInJavac() {
        var build = build(project("""
                @compote.api.Extension("demo.ext")
                module demo.app {
                    requires static compote.api;
                }
                """));

        var compiled = build.compileAll();

        assertEquals(List.of("demo.ext", "demo.app"), compiled.stream().map(CompileResult::moduleName).toList());
        var app = build.moduleToRun(compiled, null);
        assertEquals("demo.app has 1 class", TestJava.run(build.runCommand(app, List.of()).command()));
        assertEquals(app.root().resolve("build/classes"), app.runtimeModulePath().getFirst());
        assertFalse(app.runtimeModulePath().stream().anyMatch(path -> path.startsWith(dir.resolve("project/ext"))),
                "the extension module stays out of the application's module path");
    }

    @Test
    void reportsAnExtensionNamingNoModuleOfTheProject() {
        var build = build(project("""
                @compote.api.Extension("demo.nope")
                module demo.app {
                    requires static compote.api;
                }
                """));

        var problem = assertThrows(BuildException.class, build::compileAll).problems().getFirst();

        assertEquals(1, problem.location().line(), problem.toString());
        assertEquals("no module demo.nope in this project; @Extension names a module of the project, or the Maven"
                + " coordinates group:artifact:version of an extension", problem.message());
    }

    @Test
    void reportsAModuleDeclaredAsExtensionWithoutProvidingOne() {
        var build = build(project("""
                @compote.api.Extension("demo.lib")
                module demo.app {
                    requires static compote.api;
                }
                """).file("lib/src/main/java/module-info.java", "module demo.lib { }\n"));

        var problem = assertThrows(BuildException.class, build::compileAll).problems().getFirst();

        assertEquals("module demo.lib provides no compote.api.spi.CompoteExtension", problem.message());
    }

    @Test
    void reportsACycleThroughAnExtension() {
        var build = build(project("""
                @compote.api.Extension("demo.app")
                module demo.app {
                    requires static compote.api;
                }
                """));

        var problem = assertThrows(BuildException.class, build::compileAll).problems().getFirst();

        assertEquals("cycle between modules: demo.app -> demo.app", problem.message());
    }
}
