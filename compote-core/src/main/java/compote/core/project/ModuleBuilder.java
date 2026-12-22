package compote.core.project;

import compote.api.spi.CompoteExtension;
import compote.core.BuildException;
import compote.core.CompileResult;
import compote.core.Problem;
import compote.core.ProjectModel;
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
import java.util.LinkedHashMap;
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

    /** A project module another one requires: its configuration, and where its classes are or will be. */
    public record Upstream(ModuleConfig config, Path classes) {
    }

    /**
     * What the module is compiled and run against, found before compiling.
     *
     * @param dependencies       its libraries and those of the project modules it requires
     * @param extensionArtifacts the extensions it declares by coordinates, with their dependencies
     * @param shippedExtensions  the extensions shipped with Compote active in it
     */
    private record MainPlan(Resolution dependencies, Resolution extensionArtifacts,
                            List<CompoteExtension> shippedExtensions, ModulePath modulePath) {
    }

    /**
     * Resolves what the module declared by {@code config} is compiled and run against, adding
     * every problem to {@code problems} without throwing: a build stops on them, a model keeps
     * what was found.
     */
    private MainPlan mainPlan(ModuleConfig config, List<Upstream> upstream, Problems problems) {
        var found = new Problems();
        var dependencies = resolve(dependencyRoots(config, upstream), found);
        var extensionArtifacts = resolve(roots(config.extensions(), true), found);
        var shippedExtensions = Extensions.shippedActiveIn(config);
        var modulePath = modulePath(config, upstream, shippedExtensions, dependencies, found);
        // Checked against a resolution that failed, the requires would only repeat its errors.
        if (!found.hasErrors()) {
            ModulePathCheck.check(config, modulePath, found);
        }
        problems.addAll(found.list());
        return new MainPlan(dependencies, extensionArtifacts, shippedExtensions, modulePath);
    }

    /**
     * Resolves what the module's tests are compiled and run against: its dependencies and those
     * of {@code testUpstream}, its {@code @TestDependency}, and JUnit's console launcher when they
     * do not hold it. Problems are added to {@code problems}, never thrown.
     */
    private ModulePath testPlan(ModuleConfig config, List<Upstream> testUpstream, Problems problems) {
        var found = new Problems();
        var roots = new ArrayList<>(dependencyRoots(config, testUpstream));
        roots.addAll(roots(config.testDependencies(), true));
        var resolution = resolve(roots, found);
        // The engine, which the launcher follows, is looked for among what resolved.
        if (!found.hasErrors()) {
            var location = config.testDependencies().stream().map(Declaration::location).findFirst()
                    .orElse(config.location());
            try {
                var launcher = JUnitPlatform.missingLauncher(resolution, config.name(), location);
                if (launcher.isPresent()) {
                    roots.add(launcher.get());
                    resolution = resolve(roots, found);
                }
            } catch (BuildException e) {
                found.addAll(e.problems());
            }
        }
        var modulePath = modulePath(config, testUpstream, Extensions.shippedActiveIn(config), resolution, found);
        problems.addAll(found.list());
        return modulePath;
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
    public Built build(ProjectLayout layout, ModuleConfig config, List<Upstream> upstream, Map<String, Built> builtSoFar) {
        var problems = new Problems();
        var plan = mainPlan(config, upstream, problems);
        problems.throwIfErrors();

        var extensions = new ArrayList<>(plan.shippedExtensions());
        extensions.addAll(Extensions.declared(config.extensions(), plan.extensionArtifacts().artifacts(), problems));
        extensions.addAll(Extensions.ofProjectModules(config.extensionModules(),
                name -> builtSoFar.get(name).result().runtimeModulePath(), problems));
        problems.throwIfErrors();

        var modulePath = plan.modulePath();
        var sources = layout.mainSources();
        var runtimeModulePath = concat(List.of(layout.mainClasses()), modulePath.runtimePath());
        var mainClasses = new ModuleCompiler().compile(new CompileSpec(config.name(), modulePath.compilePath(), sources,
                layout.mainClasses(), layout.mainResourceFiles(), extensions, layout.mainJava(), runtimeModulePath,
                Optional.empty(), Optional.of(layout.generatedSources())), problems);
        problems.throwIfErrors();
        var mainClass = mainClass(config, mainClasses, problems);
        problems.throwIfErrors();
        var result = new CompileResult(config.name(), layout.root(), layout.mainClasses(), sources.size(),
                plan.dependencies().artifacts().size(), runtimeModulePath, mainClass, mainClasses, problems.list());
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
    public Optional<TestRun> buildTests(ProjectLayout layout, Built main, List<Upstream> testUpstream) {
        var config = main.config();
        var sources = layout.testSources();
        if (sources.isEmpty()) {
            return Optional.empty();
        }
        var problems = new Problems();
        var modulePath = testPlan(config, testUpstream, problems);
        problems.throwIfErrors();

        var jdkModules = config.testJdkModules();
        var runtimePath = concat(List.of(layout.mainClasses()), modulePath.runtimePath());
        new ModuleCompiler().compile(new CompileSpec(config.name(), concat(List.of(layout.mainClasses()),
                modulePath.compilePath()), sources, layout.testClasses(), layout.testResourceFiles(), List.of(),
                layout.testJava(), runtimePath, Optional.of(new CompileSpec.Patch(concat(modulePath.compileModules(),
                jdkModules))), Optional.empty()), problems);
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

    /**
     * The module declared by {@code config} as an IDE sees it, resolved as {@link #build} and
     * {@link #buildTests} resolve it but without compiling: its libraries, with what the module
     * and its tests use each one for, and the project modules they use. Problems are collected,
     * never thrown, so that the model holds whatever could be found.
     */
    public ProjectModel.Module model(ProjectLayout layout, ModuleConfig config, List<Upstream> upstream,
                                     List<Upstream> testUpstream, Problems problems) {
        var libraries = new LinkedHashMap<String, ProjectModel.Library>();
        for (var entry : mainPlan(config, upstream, problems).modulePath().entries()) {
            if (!projectModules.contains(entry.moduleName())) {
                libraries.put(entry.moduleName(), new ProjectModel.Library(entry.moduleName(), entry.path(),
                        entry.origin(), use(entry), ProjectModel.Use.NONE));
            }
        }
        if (!layout.testSources().isEmpty()) {
            for (var entry : testPlan(config, testUpstream, problems).entries()) {
                if (!projectModules.contains(entry.moduleName())) {
                    var library = libraries.computeIfAbsent(entry.moduleName(), name -> new ProjectModel.Library(name,
                            entry.path(), entry.origin(), ProjectModel.Use.NONE, ProjectModel.Use.NONE));
                    libraries.put(entry.moduleName(), library.usedByTests(use(entry)));
                }
            }
        }
        var projectNames = upstream.stream().map(module -> module.config().name()).toList();
        var testProjectNames = testUpstream.stream().map(module -> module.config().name())
                .filter(name -> !projectNames.contains(name)).toList();
        return new ProjectModel.Module(config.name(), layout.root(), layout.mainJava(), layout.mainResources(),
                layout.testJava(), layout.testResources(), layout.buildDir(), layout.mainClasses(), layout.testClasses(),
                layout.generatedSources(), projectNames, testProjectNames, List.copyOf(libraries.values()));
    }

    private static ProjectModel.Use use(ModulePath.Entry entry) {
        return new ProjectModel.Use(entry.compile(), entry.runtime());
    }

    /** The module's own dependencies, which keep their version, then those of the project modules it requires. */
    private static List<Root> dependencyRoots(ModuleConfig config, List<Upstream> upstream) {
        var roots = new ArrayList<Root>(roots(config.dependencies(), true));
        upstream.forEach(module -> roots.addAll(roots(module.config().dependencies(), false)));
        return roots;
    }

    /**
     * The module path of {@code config}: the shipped modules its extensions need, except those the
     * project replaces, then the project modules it requires, then the resolved libraries.
     */
    private ModulePath modulePath(ModuleConfig config, List<Upstream> upstream, List<CompoteExtension> shippedExtensions,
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
    private static Set<String> requiredAtRuntime(ModuleConfig config, List<Upstream> upstream) {
        return Stream.concat(Stream.of(config), upstream.stream().map(Upstream::config))
                .flatMap(module -> module.requires().stream())
                .filter(requirement -> !requirement.isStatic())
                .map(Requirement::moduleName)
                .collect(Collectors.toSet());
    }

    /** The output of each project module the module requires, directly or not. */
    private static List<ModulePath.Entry> projectEntries(ModuleConfig config, List<Upstream> upstream) {
        return upstream.stream()
                .map(module -> new ModulePath.Entry(module.config().name(), module.classes(),
                        "module " + module.config().name() + " of the project", null,
                        config.requirement(module.config().name()).isPresent(), true, true))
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
