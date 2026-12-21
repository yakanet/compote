package compote.core;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** Builds the project rooted at a directory. */
public final class ProjectBuild {

    private final ProjectLayout layout;

    public ProjectBuild(Path root) {
        this.layout = new ProjectLayout(root);
    }

    /**
     * Reads the module configuration and compiles the main sources.
     *
     * @throws BuildException with the file, line and cause of every error found
     */
    public CompileResult compile() {
        ModuleConfig config = new ModuleInfoReader().read(layout.moduleInfo());
        List<Problem> problems = new ArrayList<>();
        for (ModuleConfig.DeclaredDependency dependency : config.dependencies()) {
            problems.add(Problem.warning(dependency.location(),
                    "dependency resolution is not implemented yet, ignoring " + dependency.coordinates()));
        }
        return new ModuleCompiler().compile(layout, config, problems);
    }
}
