package compote.core.project;

import compote.api.spi.CompoteExtension;
import compote.core.CompileResult;
import compote.core.Problem;
import compote.core.RunCommand;
import compote.core.TestRun;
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
import compote.core.internal.FileTrees;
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
import java.util.SortedSet;
import java.util.TreeSet;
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
        var dependencies = resolve(dependencyRoots(config, upstream), problems);
        var extensionArtifacts = resolve(roots(config.extensions(), true), problems);
        problems.throwIfErrors();

        var shippedExtensions = Extensions.shippedActiveIn(config);
        var extensions = new ArrayList<>(shippedExtensions);
        extensions.addAll(Extensions.declared(config.extensions(), extensionArtifacts.artifacts(), problems));
        extensions.addAll(Extensions.ofProjectModules(config.extensionModules(),
                name -> builtSoFar.get(name).result().runtimeModulePath(), problems));
        var modulePath = modulePath(config, upstream, shippedExtensions, dependencies, problems);
        ModulePathCheck.check(config, modulePath, problems);
        problems.throwIfErrors();

        var sources = layout.mainSources();
        var runtimeModulePath = concat(List.of(layout.mainClasses()), modulePath.runtimePath());
        var mainClasses = new ModuleCompiler().compile(new CompileSpec(config.name(), modulePath.compilePath(), sources,
                layout.mainClasses(), layout.mainResourceFiles(), extensions, layout.mainJava(), runtimeModulePath,
                Optional.empty()), problems);
        problems.throwIfErrors();
        var mainClass = mainClass(config, mainClasses, problems);
        problems.throwIfErrors();
        var result = new CompileResult(config.name(), layout.root(), layout.mainClasses(), sources.size(),
                dependencies.artifacts().size(), runtimeModulePath, mainClass, mainClasses, problems.list());
        return new Built(result, config);
    }

    /**
     * Compiles the module's tests, {@code src/test/java}, into the module itself: javac patches the
     * module with them, so they see its packages and need no {@code exports}. Their dependencies
     * are resolved with the module's own, in one graph, so that the tests run against the
     * versions the module was built with. {@code testUpstream} holds the project modules the tests
     * run with: those the module requires and those its {@code @TestDependency} name, with the
     * modules they require. The tests run with
     * JUnit's console launcher, whose version follows the JUnit Platform the test engine uses
     * unless the module declares it, in the module's directory.
     *
     * @return the command running the tests, or empty when the module has none
     * @throws compote.core.BuildException with the file, line and cause of every error found
     */
    public Optional<TestRun> buildTests(ProjectLayout layout, Built main, List<Built> testUpstream) {
        var config = main.config();
        var sources = layout.testSources();
        if (sources.isEmpty()) {
            return Optional.empty();
        }
        var problems = new Problems();
        var roots = new ArrayList<>(dependencyRoots(config, testUpstream));
        roots.addAll(roots(config.testDependencies(), true));
        var resolution = resolve(roots, problems);
        problems.throwIfErrors();
        var location = config.testDependencies().stream().map(Declaration::location).findFirst().orElse(config.location());
        var launcher = JUnitPlatform.missingLauncher(resolution, config.name(), location);
        if (launcher.isPresent()) {
            roots.add(launcher.get());
            resolution = resolve(roots, problems);
        }
        var modulePath = modulePath(config, testUpstream, Extensions.shippedActiveIn(config), resolution, problems);
        problems.throwIfErrors();

        var jdkModules = config.testJdkModules();
        var runtimePath = concat(List.of(layout.mainClasses()), modulePath.runtimePath());
        new ModuleCompiler().compile(new CompileSpec(config.name(), concat(List.of(layout.mainClasses()),
                modulePath.compilePath()), sources, layout.testClasses(), layout.testResourceFiles(), List.of(),
                layout.testJava(), runtimePath, Optional.of(new CompileSpec.Patch(concat(modulePath.compileModules(),
                jdkModules)))), problems);
        problems.throwIfErrors();

        var name = config.name();
        var runtimeReads = concat(modulePath.runtimeModules(), jdkModules);
        var addModules = concat(List.of("ALL-MODULE-PATH"), jdkModules);
        var arguments = new ArrayList<>(List.of("--patch-module", name + "=" + layout.testClasses(),
                "--add-modules", String.join(",", addModules), "--add-reads", name + "=" + String.join(",", runtimeReads)));
        arguments.addAll(JUnitPlatform.launcherArguments(name, packages(layout.testClasses())));
        return Optional.of(new TestRun(name, RunCommand.onModulePath(runtimePath, arguments).in(layout.root())));
    }

    /** The packages holding classes below {@code classes}, sorted. */
    private static SortedSet<String> packages(Path classes) {
        var packages = new TreeSet<String>();
        for (var file : FileTrees.files(classes).keySet()) {
            var slash = file.lastIndexOf('/');
            if (file.endsWith(".class") && slash > 0) {
                packages.add(file.substring(0, slash).replace('/', '.'));
            }
        }
        return packages;
    }

    /** The module's own dependencies, which keep their version, then those of the project modules it requires. */
    private static List<Root> dependencyRoots(ModuleConfig config, List<Built> upstream) {
        var roots = new ArrayList<Root>(roots(config.dependencies(), true));
        upstream.forEach(built -> roots.addAll(roots(built.config().dependencies(), false)));
        return roots;
    }

    /**
     * The module path of {@code config}: the shipped modules its extensions need, except those the
     * project replaces, then the project modules it requires, then the resolved libraries.
     */
    private ModulePath modulePath(ModuleConfig config, List<Built> upstream, List<CompoteExtension> shippedExtensions,
                                  Resolution resolution, Problems problems) {
        var shipped = ShippedModule.withAnnotationsOf(shippedExtensions).stream()
                .filter(module -> !projectModules.contains(module.name()))
                .toList();
        return ModulePath.of(shipped, requiredAtRuntime(config, upstream), projectEntries(config, upstream),
                resolution.artifacts(), problems);
    }

    private static <T> List<T> concat(List<T> first, List<T> second) {
        return Stream.concat(first.stream(), second.stream()).toList();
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
