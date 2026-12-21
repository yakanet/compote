package compote.core;

import java.nio.file.Path;
import java.util.List;
import java.util.stream.Collectors;

/** The build failed; {@link #problems()} says where and why. */
public final class BuildException extends RuntimeException {

    private final List<Problem> problems;

    public BuildException(List<Problem> problems) {
        super(problems.stream().map(problem -> problem.format(Path.of(""))).collect(Collectors.joining("\n")));
        this.problems = List.copyOf(problems);
    }

    public BuildException(Problem problem) {
        this(List.of(problem));
    }

    /** Every problem reported by the failed step, errors and warnings alike. */
    public List<Problem> problems() {
        return problems;
    }
}
