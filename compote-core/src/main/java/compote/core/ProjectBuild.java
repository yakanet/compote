package compote.core;

import compote.core.compile.CompileSpec;
import compote.core.compile.Extensions;
import compote.core.compile.ModuleCompiler;
import compote.core.compile.ModulePath;
import compote.core.compile.ModulePathCheck;
import compote.core.compile.ShippedModule;
import compote.core.config.ModuleConfig.Declaration;
import compote.core.config.ModuleInfoReader;
import compote.core.config.ProjectLayout;
import compote.core.internal.Problems;
import compote.core.repository.ArtifactStore;
import compote.core.resolve.DependencyResolver;
import compote.core.resolve.DependencyResolver.Resolution;
import compote.core.resolve.DependencyResolver.Root;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

/**
 * Builds the project rooted at a directory.
 *
 * @param root     the project directory
 * @param settings where dependencies are downloaded from and stored
 */
public record ProjectBuild(Path root, ResolverSettings settings) {

    public ProjectBuild(Path root) {
        this(root, ResolverSettings.defaults());
    }

    /**
     * Reads the module configuration, resolves its dependencies and extensions, and compiles the
     * main sources.
     *
     * @throws BuildException with the file, line and cause of every error found
     */
    public CompileResult compile() {
        var layout = new ProjectLayout(root);
        rejectSeveralModules(layout);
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

    /**
     * A directory that only holds modules is not one: say which modules it holds. A directory
     * without any module is left to {@link ModuleInfoReader}, which reports the missing descriptor.
     */
    private static void rejectSeveralModules(ProjectLayout layout) {
        var modules = layout.modules();
        if (modules.isEmpty() || modules.equals(List.of(layout))) {
            return;
        }
        var names = modules.stream()
                .map(module -> layout.root().relativize(module.root()).toString())
                .collect(Collectors.joining(", "));
        throw new BuildException(Problem.error(SourceLocation.ofFile(layout.moduleInfo()),
                "not a module: this directory holds the modules " + names
                        + "; building several modules at once is not supported yet, build one from its directory"));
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
