package compote.cli;

import compote.core.BuildException;
import compote.core.CompileResult;
import compote.core.Compote;
import compote.core.Problem;
import compote.core.ProjectBuild;
import java.io.PrintStream;
import java.nio.file.Path;
import java.util.List;

/** Entry point of the {@code compote} command. */
public final class Main {

    static final int OK = 0;
    static final int BUILD_FAILED = 1;
    static final int USAGE_ERROR = 2;

    private static final String USAGE = """
            usage: %1$s <command> [options]

            commands:
              compile          compile src/main/java into build/classes

            options:
              -C, --project <dir>   project directory (default: current directory)
              -h, --help            show this help
            """.formatted(Compote.NAME);

    private final PrintStream out;
    private final PrintStream err;
    private final Path workingDirectory;

    Main(PrintStream out, PrintStream err, Path workingDirectory) {
        this.out = out;
        this.err = err;
        this.workingDirectory = workingDirectory.toAbsolutePath().normalize();
    }

    public static void main(String[] args) {
        System.exit(new Main(System.out, System.err, Path.of("")).run(args));
    }

    /** Runs the command and returns the process exit code. */
    int run(String... args) {
        String command = null;
        Path project = workingDirectory;
        for (int i = 0; i < args.length; i++) {
            String arg = args[i];
            switch (arg) {
                case "-h", "--help" -> {
                    out.print(USAGE);
                    return OK;
                }
                case "-C", "--project" -> {
                    if (i + 1 == args.length) {
                        return usageError("missing directory after " + arg);
                    }
                    i++;
                    project = workingDirectory.resolve(args[i]);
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
        return switch (command) {
            case "compile" -> compile(project);
            default -> usageError("unknown command: " + command);
        };
    }

    private int compile(Path project) {
        try {
            CompileResult result = new ProjectBuild(project).compile();
            report(result.problems());
            if (result.dependencyCount() > 0) {
                out.printf("resolved %d dependencies%n", result.dependencyCount());
            }
            out.printf("compiled %s: %d source files -> %s%n",
                    result.moduleName(), result.sourceCount(), Problem.displayPath(result.classes(), workingDirectory));
            return OK;
        } catch (BuildException e) {
            report(e.problems());
            long errors = e.problems().stream().filter(Problem::isError).count();
            err.printf("build failed: %d error(s)%n", errors);
            return BUILD_FAILED;
        }
    }

    private void report(List<Problem> problems) {
        for (Problem problem : problems) {
            err.println(problem.format(workingDirectory));
        }
    }

    private int usageError(String message) {
        err.println(Compote.NAME + ": " + message);
        err.print(USAGE);
        return USAGE_ERROR;
    }
}
