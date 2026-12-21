package compote.core;

import compote.core.ModuleConfig.Declaration;
import compote.core.resolve.ArtifactStore;
import compote.core.resolve.DependencyResolver;
import compote.core.resolve.DependencyResolver.Resolution;
import compote.core.resolve.DependencyResolver.Root;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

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
     * Reads the module configuration, resolves its dependencies and extensions, and compiles the
     * main sources.
     *
     * @throws BuildException with the file, line and cause of every error found
     */
    public CompileResult compile() {
        var problems = new Problems();
        var config = new ModuleInfoReader().read(layout.moduleInfo());
        Resolution dependencies;
        Resolution extensionArtifacts;
        try (var store = new ArtifactStore(settings)) {
            dependencies = resolve(store, config.dependencies(), problems);
            extensionArtifacts = resolve(store, config.extensions(), problems);
        }
        problems.throwIfErrors();

        var shippedExtensions = Extensions.shippedActiveIn(config);
        var extensions = new ArrayList<>(shippedExtensions);
        extensions.addAll(Extensions.declared(config.extensions(), extensionArtifacts.artifacts(), problems));
        var shipped = new ArrayList<ShippedModule>();
        shipped.add(ShippedModule.api());
        shippedExtensions.forEach(extension -> shipped.add(ShippedModule.named(extension.annotationModule())));
        var modulePath = ModulePath.of(config, shipped, dependencies.artifacts(), problems);
        ModulePathCheck.check(config, modulePath, problems);
        problems.throwIfErrors();

        var sources = layout.mainSources();
        new ModuleCompiler().compile(
                new CompileSpec(config.name(), modulePath.compilePath(), sources, layout.mainClasses(), extensions),
                problems);
        problems.throwIfErrors();

        var runtimeModulePath = new ArrayList<Path>();
        runtimeModulePath.add(layout.mainClasses());
        runtimeModulePath.addAll(modulePath.runtimePath());
        return new CompileResult(config.name(), layout.mainClasses(), sources.size(), dependencies.artifacts().size(),
                runtimeModulePath, problems.list());
    }

    /** Resolves {@code declarations}, which {@link ModuleInfoReader} already checked. */
    private static Resolution resolve(ArtifactStore store, List<Declaration> declarations, Problems problems) {
        var roots = declarations.stream()
                .map(declaration -> new Root(declaration.coordinates(), declaration.location()))
                .toList();
        var resolution = new DependencyResolver(store).resolve(roots);
        problems.addAll(resolution.problems());
        return resolution;
    }
}
