package compote.core.compile;

import compote.api.spi.CompoteExtension;
import compote.core.Problem;
import compote.core.config.ModuleConfig;
import compote.core.SourceLocation;
import compote.core.config.ModuleConfig.Declaration;
import compote.core.config.ModuleConfig.ModuleReference;
import compote.core.internal.Problems;
import compote.core.resolve.DependencyResolver.ResolvedArtifact;
import java.lang.module.FindException;
import java.lang.module.ModuleFinder;
import java.lang.module.ResolutionException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.ServiceLoader;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Finds the {@link CompoteExtension}s active in a module: those shipped with Compote whose
 * annotation module the module requires, then those it declares with {@code @Extension}, Maven
 * coordinates then modules of the project, loaded into module layers of their own.
 */
public final class Extensions {

    private Extensions() {
    }

    /** The shipped extensions whose annotation module {@code config} requires, sorted by that module. */
    public static List<CompoteExtension> shippedActiveIn(ModuleConfig config) {
        return ServiceLoader.load(ShippedModule.compoteLayer(), CompoteExtension.class).stream()
                .map(ServiceLoader.Provider::get)
                .filter(extension -> config.requirement(extension.annotationModule()).isPresent())
                .sorted(Comparator.comparing(CompoteExtension::annotationModule))
                .toList();
    }

    /**
     * Loads the extensions declared with {@code @Extension} by Maven coordinates, in declaration
     * order, from their resolved artifacts.
     */
    public static List<CompoteExtension> declared(List<Declaration> declarations, List<ResolvedArtifact> artifacts,
                                                  Problems problems) {
        if (declarations.isEmpty()) {
            return List.of();
        }
        var jars = artifacts.stream().filter(artifact -> artifact.file() != null).toList();
        var layer = layer(jars.stream().map(ResolvedArtifact::file).toList(),
                jars.stream().map(ResolvedArtifact::moduleName).collect(Collectors.toSet()),
                declarations.getFirst().location(), problems);
        if (layer.isEmpty()) {
            return List.of();
        }
        var byModule = providersByModule(layer.get());
        var extensions = new ArrayList<CompoteExtension>();
        for (var declaration : declarations) {
            jars.stream()
                    .filter(jar -> jar.direct() && jar.coordinates().id().equals(declaration.coordinates().id()))
                    .forEach(jar -> extensions.addAll(provided(declaration.coordinates() + " (module " + jar.moduleName()
                            + ")", jar.moduleName(), declaration.location(), byModule, problems)));
        }
        return extensions;
    }

    /**
     * Loads the extensions that modules of the project provide, in declaration order, from the
     * runtime module path each was compiled for: its classes, then its dependencies.
     *
     * @param runtimePath the runtime module path of a module declared, by its name
     */
    public static List<CompoteExtension> ofProjectModules(List<ModuleReference> declarations,
                                                          Function<String, List<Path>> runtimePath, Problems problems) {
        var extensions = new ArrayList<CompoteExtension>();
        for (var declaration : declarations) {
            var name = declaration.moduleName();
            var layer = layer(runtimePath.apply(name), Set.of(name), declaration.location(), problems);
            layer.ifPresent(loaded -> extensions.addAll(provided("module " + name, name, declaration.location(),
                    providersByModule(loaded), problems)));
        }
        return extensions;
    }

    /**
     * A layer, child of Compote's, holding {@code roots} and what they require from
     * {@code modulePath}. Searched after the parent layer: a module Compote holds, such as
     * compote.api, is never loaded twice, so that extensions and Compote share the same service
     * interface.
     */
    private static Optional<ModuleLayer> layer(List<Path> modulePath, Set<String> roots, SourceLocation location,
                                               Problems problems) {
        var parent = ShippedModule.compoteLayer();
        try {
            var finder = ModuleFinder.of(modulePath.toArray(Path[]::new));
            var configuration = parent.configuration().resolve(ModuleFinder.of(), finder, roots);
            return Optional.of(parent.defineModulesWithOneLoader(configuration, ClassLoader.getSystemClassLoader()));
        } catch (FindException | ResolutionException | LayerInstantiationException e) {
            problems.add(Problem.error(location, "cannot load extensions: " + e.getMessage()));
            return Optional.empty();
        }
    }

    /** The providers that modules of {@code layer} itself declare, by module name. */
    private static Map<String, List<ServiceLoader.Provider<CompoteExtension>>> providersByModule(ModuleLayer layer) {
        return ServiceLoader.load(layer, CompoteExtension.class).stream()
                .filter(provider -> provider.type().getModule().getLayer() == layer)
                .collect(Collectors.groupingBy(provider -> provider.type().getModule().getName()));
    }

    /** The extensions {@code module} provides; none is an error at the declaration. */
    private static List<CompoteExtension> provided(String declared, String module, SourceLocation location,
                                                   Map<String, List<ServiceLoader.Provider<CompoteExtension>>> byModule,
                                                   Problems problems) {
        var providers = byModule.getOrDefault(module, List.of());
        if (providers.isEmpty()) {
            problems.add(Problem.error(location, declared + " provides no " + CompoteExtension.class.getName()));
        }
        return providers.stream().map(ServiceLoader.Provider::get).toList();
    }
}
