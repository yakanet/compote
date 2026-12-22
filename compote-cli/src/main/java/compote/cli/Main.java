package compote.cli;

import compote.core.BuildException;
import compote.core.CompileResult;
import compote.core.Compote;
import compote.core.Problem;
import compote.core.ProjectBuild;
import compote.core.TestRun;
import java.io.PrintStream;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.function.IntSupplier;

/**
 * Entry point of the {@code compote} command.
 *
 * @param out              where results go
 * @param err              where problems and usage go
 * @param workingDirectory the directory relative paths start from, made absolute
 */
public record Main(PrintStream out, PrintStream err, Path workingDirectory) {

    static final int OK = 0;
    static final int BUILD_FAILED = 1;
    static final int USAGE_ERROR = 2;

    private static final String USAGE = """
            usage: %1$s <command> [options] [-- <program arguments>]

            commands:
              compile          compile src/main/java into build/classes
                               (--tests: also src/test/java into build/test-classes, without running them)
              package          compile, then write build/<module>.jar
              run              compile, then run the main class with the program arguments
              test             compile, then compile src/test/java into each module and run its tests
              dist             package, then write build/dist: lib/ with every module, bin/<module>
              model            print the project as JSON, for IDEs: modules, directories, libraries

            options:
              -C, --project <dir>   project directory (default: current directory)
              --module <name>       the module to run or distribute, when several have a main class
              -h, --help            show this help
            """.formatted(Compote.NAME);

    public Main {
        workingDirectory = workingDirectory.toAbsolutePath().normalize();
    }

    static void main(String[] args) {
        System.exit(new Main(System.out, System.err, Path.of("")).run(args));
    }

    /** Runs the command and returns the process exit code. */
    int run(String... args) {
        String command = null;
        var project = workingDirectory;
        String module = null;
        var withTests = false;
        var options = beforeSeparator(List.of(args));
        var programArguments = afterSeparator(List.of(args));
        for (int i = 0; i < options.size(); i++) {
            var arg = options.get(i);
            switch (arg) {
                case "-h", "--help" -> {
                    out.print(USAGE);
                    return OK;
                }
                case "-C", "--project" -> {
                    if (i + 1 == options.size()) {
                        return usageError("missing directory after " + arg);
                    }
                    i++;
                    project = workingDirectory.resolve(options.get(i));
                }
                case "--tests" -> withTests = true;
                case "--module" -> {
                    if (i + 1 == options.size()) {
                        return usageError("missing module name after " + arg);
                    }
                    i++;
                    module = options.get(i);
                }
                default -> {
                    if (arg.startsWith("-")) {
                        return usageError("unknown option: " + arg);
                    }
                    if (command != null) {
                        return usageError("unexpected argument: " + arg);
                    }
                    command = arg;
                }
            }
        }
        if (command == null) {
            return usageError("missing command");
        }
        if (!programArguments.isEmpty() && !command.equals("run")) {
            return usageError("program arguments are only for run");
        }
        if (withTests && !command.equals("compile")) {
            return usageError("--tests is only for compile");
        }
        var build = new ProjectBuild(project);
        var moduleName = module;
        if (withTests) {
            return building(() -> compileTests(build));
        }
        return switch (command) {
            case "compile" -> building(() -> {
                compileAll(build);
                return OK;
            });
            case "package" -> building(() -> {
                for (var result : compileAll(build)) {
                    var jar = build.packageModule(result).jar();
                    out.printf("packaged %s -> %s%n", result.moduleName(), Problem.displayPath(jar, workingDirectory));
                }
                return OK;
            });
            case "dist" -> building(() -> {
                var compiled = compileAll(build);
                var dist = build.distribute(compiled, build.moduleToRun(compiled, moduleName));
                out.printf("distribution -> %s%n", Problem.displayPath(dist, workingDirectory));
                return OK;
            });
            case "run" -> building(() -> {
                var compiled = compileAll(build);
                var runCommand = build.runCommand(build.moduleToRun(compiled, moduleName), programArguments);
                out.flush();
                return runCommand.start();
            });
            case "test" -> building(() -> test(build));
            case "model" -> building(() -> {
                out.print(ModelJson.write(build.model()));
                return OK;
            });
            default -> usageError("unknown command: " + command);
        };
    }

    /** The options and the command: the arguments before {@code --}. */
    private static List<String> beforeSeparator(List<String> args) {
        var separator = args.indexOf("--");
        if (separator < 0) {
            return args;
        }
        return args.subList(0, separator);
    }

    /** The program arguments: those after the first {@code --}. */
    private static List<String> afterSeparator(List<String> args) {
        var separator = args.indexOf("--");
        if (separator < 0) {
            return List.of();
        }
        return args.subList(separator + 1, args.size());
    }

    /** Runs the tests of every module that has some, each in a JVM of its own; fails if any fails. */
    private int test(ProjectBuild build) {
        var runs = testRuns(build);
        var failed = new ArrayList<String>();
        for (var run : runs) {
            out.printf("testing %s%n", run.moduleName());
            out.flush();
            if (run.command().start() != OK) {
                failed.add(run.moduleName());
            }
        }
        if (!failed.isEmpty()) {
            err.printf("tests failed in %s%n", String.join(", ", failed));
            return BUILD_FAILED;
        }
        return OK;
    }

    /** Compiles every module and its tests, as IDEs ask before running tests, without running them. */
    private int compileTests(ProjectBuild build) {
        testRuns(build).forEach(run -> out.printf("compiled the tests of %s%n", run.moduleName()));
        return OK;
    }

    /** Builds every module and its tests, and says so when no module has any. */
    private List<TestRun> testRuns(ProjectBuild build) {
        var runs = build.testAll();
        if (runs.isEmpty()) {
            out.println("no tests: no module has src/test/java");
        }
        return runs;
    }

    /** Compiles every module of the project, reporting each one. */
    private List<CompileResult> compileAll(ProjectBuild build) {
        var compiled = build.compileAll();
        compiled.forEach(this::compiled);
        return compiled;
    }

    private void compiled(CompileResult result) {
        report(result.problems());
        if (result.dependencyCount() > 0) {
            out.printf("resolved %d dependencies%n", result.dependencyCount());
        }
        out.printf("compiled %s: %d source files -> %s%n",
                result.moduleName(), result.sourceCount(), Problem.displayPath(result.classes(), workingDirectory));
    }

    /** Runs a command, which returns the exit code or fails with the problems of the build. */
    private int building(IntSupplier command) {
        try {
            return command.getAsInt();
        } catch (BuildException e) {
            report(e.problems());
            long errors = e.problems().stream().filter(Problem::isError).count();
            err.printf("build failed: %d error(s)%n", errors);
            return BUILD_FAILED;
        }
    }

    private void report(List<Problem> problems) {
        for (var problem : problems) {
            err.println(problem.format(workingDirectory));
        }
    }

    private int usageError(String message) {
        err.println(Compote.NAME + ": " + message);
        err.print(USAGE);
        return USAGE_ERROR;
    }
}
