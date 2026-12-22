package compote.core.project;

import compote.core.CompileResult;
import compote.core.Problem;
import compote.core.compile.CompileSpec;
import compote.core.compile.Extensions;
import compote.core.compile.ModuleCompiler;
import compote.core.compile.ModulePath;
import compote.core.compile.ModulePathCheck;
import compote.core.compile.ShippedModule;
import compote.core.config.ModuleConfig;
import compote.core.config.ModuleConfig.Declaration;
import compote.core.config.ModuleConfig.Requirement;
import compote.core.config.ProjectLayout;
import compote.core.internal.Problems;
import compote.core.resolve.DependencyResolver;
import compote.core.resolve.DependencyResolver.Resolution;
import compote.core.resolve.DependencyResolver.Root;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Builds one module of a project: resolves its dependencies and extensions, then compiles it
 * against them and against the project modules it requires, built before it.
 *
 * @param resolver       resolves libraries, shared by the modules of a build so that each POM is
 *                       read once
 * @param projectModules the names of every module of the project, which replace the modules of
 *                       the same name shipped with Compote
 */
public record ModuleBuilder(DependencyResolver resolver, Set<String> projectModules) {

    public ModuleBuilder {
        projectModules = Set.copyOf(projectModules);
    }

    /** A built module, and the configuration the modules requiring it read. */
    public record Built(CompileResult result, ModuleConfig config) {
    }

    /**
     * Builds the module declared by {@code config} in {@code layout}, after {@code upstream}, the
     * project modules it requires, directly or not. Their dependencies are resolved with the
     * module's own, in one graph: the module's declarations keep their version, and otherwise the
     * highest version requested wins. The project modules it declares as extensions are taken
     * from {@code builtSoFar}, the modules built before it, and loaded as they were compiled to run.
     *
     * @throws compote.core.BuildException with the file, line and cause of every error found
     */
    public Built build(ProjectLayout layout, ModuleConfig config, List<Built> upstream, Map<String, Built> builtSoFar) {
        var problems = new Problems();
        var roots = new ArrayList<Root>(roots(config.dependencies(), true));
        upstream.forEach(built -> roots.addAll(roots(built.config().dependencies(), false)));
        var dependencies = resolve(roots, problems);
        var extensionArtifacts = resolve(roots(config.extensions(), true), problems);
        problems.throwIfErrors();

        var shippedExtensions = Extensions.shippedActiveIn(config);
        var extensions = new ArrayList<>(shippedExtensions);
        extensions.addAll(Extensions.declared(config.extensions(), extensionArtifacts.artifacts(), problems));
        extensions.addAll(Extensions.ofProjectModules(config.extensionModules(),
                name -> builtSoFar.get(name).result().runtimeModulePath(), problems));
        var shipped = ShippedModule.withAnnotationsOf(shippedExtensions).stream()
                .filter(module -> !projectModules.contains(module.name()))
                .toList();
        var modulePath = ModulePath.of(shipped, requiredAtRuntime(config, upstream), projectEntries(config, upstream),
                dependencies.artifacts(), problems);
        ModulePathCheck.check(config, modulePath, problems);
        problems.throwIfErrors();

        var sources = layout.mainSources();
        var runtimeModulePath = new ArrayList<Path>();
        runtimeModulePath.add(layout.mainClasses());
        runtimeModulePath.addAll(modulePath.runtimePath());
        var mainClasses = new ModuleCompiler().compile(new CompileSpec(config.name(), modulePath.compilePath(), sources,
                layout.mainClasses(), layout.mainResourceFiles(), extensions, layout.mainJava(), runtimeModulePath), problems);
        problems.throwIfErrors();
        var mainClass = mainClass(config, mainClasses, problems);
        problems.throwIfErrors();
        var result = new CompileResult(config.name(), layout.root(), layout.mainClasses(), sources.size(),
                dependencies.artifacts().size(), runtimeModulePath, mainClass, mainClasses, problems.list());
        return new Built(result, config);
    }

    private static List<Root> roots(List<Declaration> declarations, boolean direct) {
        return declarations.stream()
                .map(declaration -> new Root(declaration.coordinates(), declaration.location(), direct))
                .toList();
    }

    private Resolution resolve(List<Root> roots, Problems problems) {
        var resolution = resolver.resolve(roots);
        problems.addAll(resolution.problems());
        return resolution;
    }

    /** The modules required without {@code static} by the module or by a project module it requires. */
    private static Set<String> requiredAtRuntime(ModuleConfig config, List<Built> upstream) {
        return Stream.concat(Stream.of(config), upstream.stream().map(Built::config))
                .flatMap(module -> module.requires().stream())
                .filter(requirement -> !requirement.isStatic())
                .map(Requirement::moduleName)
                .collect(Collectors.toSet());
    }

    /** The output of each project module the module requires, directly or not. */
    private static List<ModulePath.Entry> projectEntries(ModuleConfig config, List<Built> upstream) {
        return upstream.stream()
                .map(built -> new ModulePath.Entry(built.result().moduleName(), built.result().classes(),
                        "module " + built.result().moduleName() + " of the project", null,
                        config.requirement(built.result().moduleName()).isPresent(), true, true))
                .toList();
    }

    /** The class {@code @MainClass} names, which must have a main method, or else the only class with one. */
    private static Optional<String> mainClass(ModuleConfig config, List<String> mainClasses, Problems problems) {
        if (config.mainClass().isPresent()) {
            var declared = config.mainClass().get();
            if (!mainClasses.contains(declared.binaryName())) {
                problems.add(Problem.error(declared.location(), "@MainClass " + declared.binaryName() + ": "
                        + config.name() + " has no class of that name with a static main method"));
            }
            return Optional.of(declared.binaryName());
        }
        if (mainClasses.size() == 1) {
            return Optional.of(mainClasses.getFirst());
        }
        return Optional.empty();
    }
}
