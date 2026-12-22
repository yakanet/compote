package compote.core;

import compote.core.archive.Distribution;
import compote.core.archive.JarWriter;
import compote.core.config.ModuleConfig;
import compote.core.config.ModuleInfoReader;
import compote.core.config.ProjectLayout;
import compote.core.internal.Problems;
import compote.core.project.ModuleBuilder;
import compote.core.project.ModuleGraph;
import compote.core.repository.ArtifactStore;
import compote.core.resolve.DependencyResolver;
import java.lang.module.ModuleFinder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.jar.JarFile;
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
     * main sources of the module this directory holds.
     *
     * @throws BuildException with the file, line and cause of every error found, or when the
     *                        directory holds several modules
     */
    public CompileResult compile() {
        rejectSeveralModules(new ProjectLayout(root));
        return compileAll().getFirst();
    }

    /**
     * Compiles every module of the project, this directory or the modules below it (see
     * {@link ProjectLayout#modules()}), each after the project modules it requires, which it is
     * compiled and run against, and after those it declares as extensions, which run in javac
     * while it compiles.
     *
     * @return the modules compiled, in build order
     * @throws BuildException with the file, line and cause of every error found
     */
    public List<CompileResult> compileAll() {
        return build(session -> {
        });
    }

    /**
     * Compiles every module of the project as {@link #compileAll} does, then the tests of each
     * module that has some, {@code src/test/java}, into the module itself. Tests are compiled once
     * every module is built, since they may use any module of the project.
     *
     * @return the tests to run, in build order
     * @throws BuildException with the file, line and cause of every error found
     */
    public List<TestRun> testAll() {
        var tests = new ArrayList<TestRun>();
        build(session -> session.ordered().forEach(config -> session.buildTests(config).ifPresent(tests::add)));
        return tests;
    }

    /** A build of the project once every module is built, while the libraries of the build are at hand. */
    private record Session(ModuleBuilder builder, Project project, Map<String, ModuleBuilder.Built> built) {

        List<ModuleConfig> ordered() {
            return project.ordered();
        }

        Optional<TestRun> buildTests(ModuleConfig config) {
            return builder.buildTests(project.layoutOf().get(config.name()), built.get(config.name()),
                    project.testUpstream(config));
        }
    }

    /**
     * The project as an IDE needs it: every module, its source directories and outputs, the
     * project modules it uses and the libraries it is compiled, run and tested against. Nothing is
     * compiled, so that a project with compilation errors still has a model; dependencies are
     * resolved, and downloaded when missing.
     *
     * @throws BuildException when a {@code module-info.java} cannot be read, or modules form a cycle
     */
    public ProjectModel model() {
        var project = readProject();
        var problems = new Problems();
        var modules = new ArrayList<ProjectModel.Module>();
        try (var store = new ArtifactStore(settings)) {
            var builder = new ModuleBuilder(new DependencyResolver(store), project.graph().modules().keySet());
            for (var config : project.ordered()) {
                modules.add(builder.model(project.layoutOf().get(config.name()), config, project.upstream(config),
                        project.testUpstream(config), problems));
            }
        }
        return new ProjectModel(root, modules, problems.list());
    }

    /**
     * The modules of the project, read but not built.
     *
     * @param ordered  the modules in build order
     * @param layoutOf the directory layout of each module, by name
     */
    private record Project(ModuleGraph graph, List<ModuleConfig> ordered, Map<String, ProjectLayout> layoutOf) {

        /** The project modules {@code module} requires, directly or not, in build order. */
        List<ModuleBuilder.Upstream> upstream(ModuleConfig module) {
            return upstreams(graph.upstream(module, ordered));
        }

        /** The project modules the tests of {@code module} run with, in build order. */
        List<ModuleBuilder.Upstream> testUpstream(ModuleConfig module) {
            return upstreams(graph.testUpstream(module, ordered));
        }

        private List<ModuleBuilder.Upstream> upstreams(List<ModuleConfig> modules) {
            return modules.stream()
                    .map(module -> new ModuleBuilder.Upstream(module, layoutOf.get(module.name()).mainClasses()))
                    .toList();
        }
    }

    /** Reads every {@code module-info.java} of the project and orders the modules. */
    private Project readProject() {
        var layouts = new ProjectLayout(root).modules();
        if (layouts.isEmpty()) {
            layouts = List.of(new ProjectLayout(root));
        }
        var configs = new ArrayList<ModuleConfig>();
        var layoutOf = new HashMap<String, ProjectLayout>();
        var problems = new ArrayList<Problem>();
        for (var layout : layouts) {
            try {
                var config = new ModuleInfoReader().read(layout.moduleInfo());
                configs.add(config);
                layoutOf.put(config.name(), layout);
            } catch (BuildException e) {
                problems.addAll(e.problems());
            }
        }
        if (!problems.isEmpty()) {
            throw new BuildException(problems);
        }
        var graph = ModuleGraph.of(configs);
        return new Project(graph, graph.ordered(), layoutOf);
    }

    /** Builds every module in build order, then runs {@code after}; returns them compiled, in that order. */
    private List<CompileResult> build(Consumer<Session> after) {
        var project = readProject();
        var built = new HashMap<String, ModuleBuilder.Built>();
        try (var store = new ArtifactStore(settings)) {
            var builder = new ModuleBuilder(new DependencyResolver(store), project.graph().modules().keySet());
            for (var config : project.ordered()) {
                var module = builder.build(project.layoutOf().get(config.name()), config, project.upstream(config), built);
                built.put(config.name(), module);
            }
            after.accept(new Session(builder, project, built));
        }
        return project.ordered().stream().map(config -> built.get(config.name()).result()).toList();
    }

    /**
     * Writes the jar of the compiled module, {@code build/<module>.jar}, reproducibly: see
     * {@link JarWriter}.
     *
     * @throws BuildException when the resources hold a manifest, or {@code SOURCE_DATE_EPOCH} is not a number
     */
    public PackageResult packageModule(CompileResult compiled) {
        var layout = new ProjectLayout(compiled.root());
        var manifest = layout.mainResources().resolve(JarFile.MANIFEST_NAME);
        if (Files.exists(manifest)) {
            throw new BuildException(Problem.error(SourceLocation.ofFile(manifest),
                    "the build writes the jar's manifest: remove this file"));
        }
        var jar = layout.buildDir().resolve(compiled.moduleName() + ".jar");
        writeJar(jar, compiled.classes(), compiled.mainClass());
        return new PackageResult(compiled, jar);
    }

    /** Writes a jar of {@code classes} at the time {@code SOURCE_DATE_EPOCH} gives, or the default one. */
    private static void writeJar(Path jar, Path classes, Optional<String> mainClass) {
        Instant timestamp;
        try {
            timestamp = JarWriter.timestamp(System.getenv());
        } catch (IllegalArgumentException e) {
            throw new BuildException(Problem.error(null, e.getMessage()));
        }
        new JarWriter(timestamp).write(jar, classes, mainClass);
    }

    /** The name of the module compiled into {@code classes}. */
    private static String moduleName(Path classes) {
        return ModuleFinder.of(classes).findAll().stream().findFirst()
                .map(reference -> reference.descriptor().name())
                .orElseThrow(() -> new IllegalStateException("no module in " + classes));
    }

    /**
     * Writes {@code build/dist/} next to {@code app}: {@code lib/} with the jar of the module, of
     * the project modules it requires and of its dependencies, and {@code bin/<module>}, a script
     * running it with {@code java --module-path lib -m module/main}. Modules and their
     * {@code module-info}, signatures and services stay as they are: nothing is merged.
     *
     * @param compiled every module of the build, so that the project modules {@code app} requires
     *                 are packaged too
     * @throws BuildException when {@code app} has no main class
     */
    public Path distribute(List<CompileResult> compiled, CompileResult app) {
        var moduleAndMain = moduleAndMain(app);
        var byClasses = compiled.stream().collect(Collectors.toMap(CompileResult::classes, Function.identity()));
        var build = new ProjectLayout(app.root()).buildDir();
        var jars = new ArrayList<Path>();
        for (var entry : app.runtimeModulePath()) {
            if (byClasses.containsKey(entry)) {
                jars.add(packageModule(byClasses.get(entry)).jar());
            } else if (Files.isDirectory(entry)) {
                // A module shipped with Compote, when Compote runs from its build output.
                var jar = build.resolve("shipped").resolve(moduleName(entry) + ".jar");
                writeJar(jar, entry, Optional.empty());
                jars.add(jar);
            } else {
                jars.add(entry);
            }
        }
        var distribution = new Distribution(build.resolve("dist"), moduleAndMain);
        distribution.write(jars);
        return distribution.root();
    }

    /**
     * The command running the compiled module in a JVM of its own, with {@code arguments}.
     *
     * @throws BuildException when the module has no main class, or several and no {@code @MainClass}
     */
    public RunCommand runCommand(CompileResult compiled, List<String> arguments) {
        var command = new ArrayList<String>(List.of("-m", moduleAndMain(compiled)));
        command.addAll(arguments);
        return RunCommand.onModulePath(compiled.runtimeModulePath(), command);
    }

    /**
     * {@code module/main class}, as {@code java -m} takes it.
     *
     * @throws BuildException when the module has no main class, or several and no {@code @MainClass}
     */
    private static String moduleAndMain(CompileResult compiled) {
        var mainClass = compiled.mainClass().orElseThrow(() -> new BuildException(Problem.error(
                SourceLocation.ofFile(new ProjectLayout(compiled.root()).moduleInfo()), noMainClass(compiled))));
        return compiled.moduleName() + "/" + mainClass;
    }

    /**
     * The module to run among {@code compiled}: the one named {@code moduleName} when given,
     * otherwise the only one with a main class.
     *
     * @throws BuildException when there is no such module, or several
     */
    public CompileResult moduleToRun(List<CompileResult> compiled, String moduleName) {
        var location = SourceLocation.ofFile(root);
        if (moduleName != null) {
            return compiled.stream().filter(module -> module.moduleName().equals(moduleName)).findFirst()
                    .orElseThrow(() -> new BuildException(Problem.error(location, "no module " + moduleName + " here: "
                            + compiled.stream().map(CompileResult::moduleName).collect(Collectors.joining(", ")))));
        }
        if (compiled.size() == 1) {
            return compiled.getFirst();
        }
        var runnable = compiled.stream().filter(module -> module.mainClass().isPresent()).toList();
        if (runnable.size() == 1) {
            return runnable.getFirst();
        }
        if (runnable.isEmpty()) {
            throw new BuildException(Problem.error(location, "no module here has a main class"));
        }
        var names = runnable.stream().map(CompileResult::moduleName).collect(Collectors.joining(", "));
        throw new BuildException(Problem.error(location, "several modules have a main class: " + names
                + "; choose one with --module"));
    }

    private static String noMainClass(CompileResult compiled) {
        if (compiled.mainClasses().isEmpty()) {
            return "no main class: no class of " + compiled.moduleName() + " has a static main method";
        }
        return "several main classes: " + String.join(", ", compiled.mainClasses()) + "; choose one with @MainClass";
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
                "not a module: this directory holds the modules " + names + "; build them all with compileAll"
                        + " (the compile command does), or one from its directory"));
    }
}
