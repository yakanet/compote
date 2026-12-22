package compote.core;

import compote.core.compile.CompileSpec;
import compote.core.compile.Extensions;
import compote.core.compile.ModuleCompiler;
import compote.core.compile.ModulePath;
import compote.core.compile.ModulePathCheck;
import compote.core.compile.ShippedModule;
import compote.core.archive.JarWriter;
import compote.core.config.ModuleConfig;
import compote.core.config.ModuleConfig.Declaration;
import compote.core.config.ModuleInfoReader;
import compote.core.config.ProjectLayout;
import compote.core.internal.Problems;
import compote.core.repository.ArtifactStore;
import compote.core.resolve.DependencyResolver;
import compote.core.resolve.DependencyResolver.Resolution;
import compote.core.resolve.DependencyResolver.Root;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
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
        var shipped = ShippedModule.withAnnotationsOf(shippedExtensions);
        var modulePath = ModulePath.of(config, shipped, dependencies.artifacts(), problems);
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
        return new CompileResult(config.name(), layout.mainClasses(), sources.size(), dependencies.artifacts().size(),
                runtimeModulePath, mainClass, mainClasses, problems.list());
    }

    /**
     * Writes the jar of the compiled module, {@code build/<module>.jar}, reproducibly: see
     * {@link JarWriter}.
     *
     * @throws BuildException when the resources hold a manifest, or {@code SOURCE_DATE_EPOCH} is not a number
     */
    public PackageResult packageModule(CompileResult compiled) {
        var layout = new ProjectLayout(root);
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
                SourceLocation.ofFile(new ProjectLayout(root).moduleInfo()), noMainClass(compiled))));
        var command = new ArrayList<String>();
        command.add(Path.of(System.getProperty("java.home"), "bin", "java").toString());
        command.addAll(List.of("--module-path", compiled.runtimeModulePath().stream().map(Path::toString)
                .collect(Collectors.joining(File.pathSeparator))));
        command.addAll(List.of("-m", compiled.moduleName() + "/" + mainClass));
        command.addAll(arguments);
        return new RunCommand(command);
    }

    private static String noMainClass(CompileResult compiled) {
        if (compiled.mainClasses().isEmpty()) {
            return "no main class: no class of " + compiled.moduleName() + " has a public static void main(String[]) method";
        }
        return "several main classes: " + String.join(", ", compiled.mainClasses()) + "; choose one with @MainClass";
    }

    /** The class {@code @MainClass} names, which must have a main method, or else the only class with one. */
    private static Optional<String> mainClass(ModuleConfig config, List<String> mainClasses, Problems problems) {
        if (config.mainClass().isPresent()) {
            var declared = config.mainClass().get();
            if (!mainClasses.contains(declared.binaryName())) {
                problems.add(Problem.error(declared.location(), "@MainClass " + declared.binaryName() + ": "
                        + config.name() + " has no class of that name with a public static void main(String[]) method"));
            }
            return Optional.of(declared.binaryName());
        }
        if (mainClasses.size() == 1) {
            return Optional.of(mainClasses.getFirst());
        }
        return Optional.empty();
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
