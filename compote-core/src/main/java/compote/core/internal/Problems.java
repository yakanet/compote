package compote.core.internal;

import compote.core.BuildException;
import compote.core.Problem;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/** The problems of one module's build, collected phase after phase. */
public final class Problems {

    private final List<Problem> problems = new ArrayList<>();

    public void add(Problem problem) {
        problems.add(problem);
    }

    public void addAll(Collection<Problem> more) {
        problems.addAll(more);
    }

    public List<Problem> list() {
        return List.copyOf(problems);
    }

    public boolean hasErrors() {
        return problems.stream().anyMatch(Problem::isError);
    }

    /** Ends the build if any error was collected so far, reporting every problem. */
    public void throwIfErrors() {
        if (hasErrors()) {
            throw new BuildException(problems);
        }
    }
}
