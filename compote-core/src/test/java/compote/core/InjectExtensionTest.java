package compote.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Dependency injection resolved at compile time, active in modules that require jakarta.inject. */
class InjectExtensionTest {

    private static final String MODULE_INFO = """
            import compote.api.Dependency;

            @Dependency("jakarta.inject:jakarta.inject-api:2.0.1")
            module demo.app {
                requires static compote.api;
                requires jakarta.inject;
            }
            """;

    /** The jakarta.inject types the extension relies on, as declared by the specification. */
    private static final Map<String, String> JAKARTA_INJECT = Map.of(
            "module-info.java", "module jakarta.inject { exports jakarta.inject; }",
            "jakarta/inject/Inject.java", annotation("Inject", "@Target({METHOD, CONSTRUCTOR, FIELD})", ""),
            "jakarta/inject/Qualifier.java", annotation("Qualifier", "@Target(ANNOTATION_TYPE)", ""),
            "jakarta/inject/Scope.java", annotation("Scope", "@Target(ANNOTATION_TYPE)", ""),
            "jakarta/inject/Named.java", annotation("Named", "@Qualifier", "String value() default \"\";"),
            "jakarta/inject/Singleton.java", annotation("Singleton", "@Scope", ""),
            "jakarta/inject/Provider.java", "package jakarta.inject; public interface Provider<T> { T get(); }");

    private static byte[] jakartaInject;

    @TempDir
    Path dir;

    private TestRepository repository;
    private TestProject project;

    private static String annotation(String name, String meta, String body) {
        return """
                package jakarta.inject;

                import static java.lang.annotation.ElementType.*;
                import java.lang.annotation.*;

                @Retention(RetentionPolicy.RUNTIME)
                %s
                public @interface %s { %s }
                """.formatted(meta, name, body);
    }

    /** Compiled once: every test puts the same jar in a repository of its own. */
    @BeforeAll
    static void compileJakartaInject(@TempDir Path buildDir) {
        jakartaInject = TestJava.moduleJar(buildDir, JAKARTA_INJECT);
    }

    @BeforeEach
    void setUp() {
        repository = new TestRepository(dir.resolve("remote"));
        repository.pom("jakarta.inject:jakarta.inject-api:2.0.1", "")
                .jar("jakarta.inject:jakarta.inject-api:2.0.1", jakartaInject);
        project = new TestProject(dir.resolve("app")).moduleInfo(MODULE_INFO);
    }

    private ProjectBuild build() {
        return new ProjectBuild(project.root(), repository.settings(dir.resolve("local")));
    }

    private Problem firstProblem() {
        return assertThrows(BuildException.class, () -> build().compile()).problems().getFirst();
    }

    @Test
    void wiresConstructorsAtCompileTime() {
        project.file("src/main/java/demo/Clock.java", """
                        package demo;

                        public interface Clock {
                            long now();
                        }
                        """)
                .file("src/main/java/demo/FixedClock.java", """
                        package demo;

                        @jakarta.inject.Singleton
                        public class FixedClock implements Clock {
                            public long now() {
                                return 42;
                            }
                        }
                        """)
                .file("src/main/java/demo/Greeter.java", """
                        package demo;

                        import jakarta.inject.Inject;
                        import jakarta.inject.Named;
                        import jakarta.inject.Provider;

                        public class Greeter {
                            private final Clock clock;
                            private final String name;
                            private final Provider<Audit> audit;

                            @Inject
                            public Greeter(Clock clock, @Named("user") Name name, Provider<Audit> audit) {
                                this.clock = clock;
                                this.name = name.value();
                                this.audit = audit;
                            }

                            public String greet() {
                                return "hello " + name + " at " + clock.now() + ", " + audit.get().count();
                            }
                        }
                        """)
                .file("src/main/java/demo/Name.java", """
                        package demo;

                        @jakarta.inject.Named("user")
                        @jakarta.inject.Singleton
                        public record Name(String value) {
                            public Name() {
                                this("compote");
                            }
                        }
                        """)
                .file("src/main/java/demo/Audit.java", """
                        package demo;

                        import jakarta.inject.Inject;
                        import jakarta.inject.Provider;
                        import jakarta.inject.Singleton;

                        @Singleton
                        public class Audit {
                            private final Provider<Greeter> greeters;
                            private int count;

                            @Inject
                            public Audit(Provider<Greeter> greeters) {
                                this.greeters = greeters;
                            }

                            public int count() {
                                return ++count;
                            }
                        }
                        """)
                .file("src/main/java/demo/Main.java", """
                        package demo;

                        import demo.app.Beans;

                        public class Main {
                            public static void main(String[] args) {
                                var first = Beans.get(Greeter.class);
                                var second = Beans.get(Greeter.class);
                                System.out.println(first.greet());
                                System.out.println(second.greet());
                                System.out.println(first != second);
                                System.out.println(Beans.get(Clock.class) == Beans.get(FixedClock.class));
                            }
                        }
                        """);

        var result = build().compile();

        assertEquals(List.of(), result.problems());
        assertEquals("hello compote at 42, 1\nhello compote at 42, 2\ntrue\ntrue",
                TestJava.run(result.runtimeModulePath(), "demo.app/demo.Main"));
    }

    @Test
    void injectsWhatFactoryMethodsReturnIncludingValuesComputedAtBuildTime() {
        project.file("src/main/java/demo/Settings.java", """
                        package demo;

                        import compote.api.Comptime;
                        import jakarta.inject.Singleton;
                        import java.time.Clock;
                        import java.time.Instant;
                        import java.time.ZoneOffset;
                        import java.util.List;

                        public final class Settings {
                            @Singleton
                            public static Clock clock() {
                                return Clock.fixed(Instant.EPOCH, ZoneOffset.UTC);
                            }

                            @Comptime
                            @Singleton
                            public static List<String> words() {
                                return List.of("computed", "at", "build", "time");
                            }
                        }
                        """)
                .file("src/main/java/demo/Report.java", """
                        package demo;

                        import jakarta.inject.Inject;
                        import java.time.Clock;
                        import java.util.List;

                        public class Report {
                            private final String text;

                            @Inject
                            public Report(Clock clock, List<String> words) {
                                this.text = String.join(" ", words) + ", " + clock.instant();
                            }

                            public String text() {
                                return text;
                            }
                        }
                        """)
                .file("src/main/java/demo/Main.java", """
                        package demo;

                        public class Main {
                            public static void main(String[] args) {
                                System.out.println(demo.app.Beans.get(Report.class).text());
                                System.out.println(demo.app.Beans.get(java.util.List.class) == Settings.words());
                            }
                        }
                        """);

        var result = build().compile();

        assertEquals(List.of(), result.problems());
        assertEquals("computed at build time, 1970-01-01T00:00:00Z\ntrue",
                TestJava.run(result.runtimeModulePath(), "demo.app/demo.Main"));
    }

    @Test
    void rejectsFactoryMethodsThatAreNotStatic() {
        project.file("src/main/java/demo/Settings.java", """
                package demo;

                public class Settings {
                    @jakarta.inject.Singleton
                    public Runnable task() {
                        return () -> { };
                    }
                }
                """);

        var problem = firstProblem();

        assertEquals(5, problem.location().line(), problem.toString());
        assertEquals("a factory method must be static", problem.message());
    }

    @Test
    void reportsMissingBeanAtItsParameter() {
        project.file("src/main/java/demo/Service.java", """
                package demo;

                public class Service {
                    @jakarta.inject.Inject
                    public Service(Runnable task) {
                    }
                }
                """);

        var problem = firstProblem();

        assertEquals(5, problem.location().line(), problem.toString());
        assertTrue(problem.message().startsWith("no bean of type java.lang.Runnable"), problem.message());
    }

    @Test
    void reportsAmbiguousBeans() {
        project.file("src/main/java/demo/Beans.java", """
                package demo;

                public class Beans {
                    @jakarta.inject.Singleton
                    public static class First implements Runnable {
                        public void run() {
                        }
                    }

                    @jakarta.inject.Singleton
                    public static class Second implements Runnable {
                        public void run() {
                        }
                    }

                    public static class User {
                        @jakarta.inject.Inject
                        public User(Runnable task) {
                        }
                    }
                }
                """);

        var problem = firstProblem();

        assertEquals(18, problem.location().line(), problem.toString());
        assertTrue(problem.message().startsWith(
                "several beans of type java.lang.Runnable: demo.Beans$First, demo.Beans$Second"), problem.message());
    }

    @Test
    void reportsConstructorCycles() {
        project.file("src/main/java/demo/A.java", """
                        package demo;

                        public class A {
                            @jakarta.inject.Inject
                            public A(B b) {
                            }
                        }
                        """)
                .file("src/main/java/demo/B.java", """
                        package demo;

                        public class B {
                            @jakarta.inject.Inject
                            public B(A a) {
                            }
                        }
                        """);

        var problem = firstProblem();

        assertTrue(problem.message().startsWith("dependency cycle: demo.A -> demo.B -> demo.A"), problem.message());
    }

    @Test
    void reportsLookupOfMissingBeanAtCompileTime() {
        project.file("src/main/java/demo/Main.java", """
                package demo;

                public class Main {
                    public static void main(String[] args) {
                        demo.app.Beans.get(Runnable.class).run();
                    }
                }
                """);

        var problem = firstProblem();

        assertEquals(5, problem.location().line(), problem.toString());
        assertEquals("no bean of type java.lang.Runnable without qualifier", problem.message());
    }

    @Test
    void rejectsFieldInjection() {
        project.file("src/main/java/demo/Service.java", """
                package demo;

                @jakarta.inject.Singleton
                public class Service {
                    @jakarta.inject.Inject
                    Runnable task;
                }
                """);

        var problem = firstProblem();

        assertEquals(6, problem.location().line(), problem.toString());
        assertTrue(problem.message().startsWith("only constructors are injected"), problem.message());
    }
}
