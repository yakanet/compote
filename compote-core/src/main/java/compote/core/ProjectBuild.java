package compote.core;

import compote.core.archive.JarWriter;
import compote.core.config.ModuleConfig;
import compote.core.config.ModuleInfoReader;
import compote.core.config.ProjectLayout;
import compote.core.project.ModuleBuilder;
import compote.core.project.ModuleGraph;
import compote.core.repository.ArtifactStore;
import compote.core.resolve.DependencyResolver;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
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
     * compiled and run against.
     *
     * @return the modules compiled, in build order
     * @throws BuildException with the file, line and cause of every error found
     */
    public List<CompileResult> compileAll() {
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
        var ordered = graph.ordered();
        var built = new HashMap<String, ModuleBuilder.Built>();
        try (var store = new ArtifactStore(settings)) {
            var builder = new ModuleBuilder(new DependencyResolver(store), graph.modules().keySet());
            for (var config : ordered) {
                var upstream = graph.upstream(config, ordered).stream().map(module -> built.get(module.name())).toList();
                built.put(config.name(), builder.build(layoutOf.get(config.name()), config, upstream));
            }
        }
        return ordered.stream().map(config -> built.get(config.name()).result()).toList();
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
        Instant timestamp;
        try {
            timestamp = JarWriter.timestamp(System.getenv());
        } catch (IllegalArgumentException e) {
            throw new BuildException(Problem.error(null, e.getMessage()));
        }
        var jar = layout.buildDir().resolve(compiled.moduleName() + ".jar");
        new JarWriter(timestamp).write(jar, compiled.classes(), compiled.mainClass());
        return new PackageResult(compiled, jar);
    }

    /**
     * The command running the compiled module in a JVM of its own, with {@code arguments}.
     *
     * @throws BuildException when the module has no main class, or several and no {@code @MainClass}
     */
    public RunCommand runCommand(CompileResult compiled, List<String> arguments) {
        var mainClass = compiled.mainClass().orElseThrow(() -> new BuildException(Problem.error(
                SourceLocation.ofFile(new ProjectLayout(compiled.root()).moduleInfo()), noMainClass(compiled))));
        var command = new ArrayList<String>();
        command.add(Path.of(System.getProperty("java.home"), "bin", "java").toString());
        command.addAll(List.of("--module-path", compiled.runtimeModulePath().stream().map(Path::toString)
                .collect(Collectors.joining(File.pathSeparator))));
        command.addAll(List.of("-m", compiled.moduleName() + "/" + mainClass));
        command.addAll(arguments);
        return new RunCommand(command);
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
