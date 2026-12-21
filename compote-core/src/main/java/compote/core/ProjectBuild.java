package compote.core;

import compote.core.resolve.ArtifactStore;
import compote.core.resolve.Coordinates;
import compote.core.resolve.DependencyResolver;
import compote.core.resolve.DependencyResolver.Resolution;
import compote.core.resolve.DependencyResolver.Root;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import javax.annotation.processing.Processor;

/** Builds the project rooted at a directory. */
public final class ProjectBuild {

    private final ProjectLayout layout;
    private final ResolverSettings settings;

    public ProjectBuild(Path root) {
        this(root, ResolverSettings.defaults());
    }

    public ProjectBuild(Path root, ResolverSettings settings) {
        this.layout = new ProjectLayout(root);
        this.settings = settings;
    }

    /**
     * Reads the module configuration, resolves its dependencies and compiles the main sources.
     *
     * @throws BuildException with the file, line and cause of every error found
     */
    public CompileResult compile() {
        Problems problems = new Problems();
        ModuleConfig config = new ModuleInfoReader().read(layout.moduleInfo());
        Resolution resolution = resolve(roots(config, problems), problems);
        problems.throwIfErrors();

        List<Extensions.Extension> extensions = Extensions.activeIn(config);
        List<ShippedModule> shipped = new ArrayList<>();
        shipped.add(ShippedModule.api());
        extensions.forEach(extension -> shipped.add(extension.module()));
        ModulePath modulePath = ModulePath.of(config, shipped, resolution.artifacts(), problems);
        ModulePathCheck.check(config, modulePath, problems);
        problems.throwIfErrors();

        List<Path> sources = layout.mainSources();
        List<Processor> processors = extensions.stream().map(extension -> extension.provider().get()).toList();
        new ModuleCompiler().compile(
                new CompileSpec(modulePath.compilePath(), sources, layout.mainClasses(), processors), problems);
        problems.throwIfErrors();

        List<Path> runtimeModulePath = new ArrayList<>();
        runtimeModulePath.add(layout.mainClasses());
        runtimeModulePath.addAll(modulePath.runtimePath());
        return new CompileResult(config.name(), layout.mainClasses(), sources.size(), resolution.artifacts().size(),
                runtimeModulePath, problems.list());
    }

    private static List<Root> roots(ModuleConfig config, Problems problems) {
        List<Root> roots = new ArrayList<>();
        for (ModuleConfig.DeclaredDependency dependency : config.dependencies()) {
            try {
                roots.add(new Root(Coordinates.parse(dependency.coordinates()), dependency.location()));
            } catch (IllegalArgumentException e) {
                problems.add(Problem.error(dependency.location(), e.getMessage()));
            }
        }
        return roots;
    }

    private Resolution resolve(List<Root> roots, Problems problems) {
        try (ArtifactStore store = new ArtifactStore(settings)) {
            Resolution resolution = new DependencyResolver(store).resolve(roots);
            problems.addAll(resolution.problems());
            return resolution;
        }
    }
}
