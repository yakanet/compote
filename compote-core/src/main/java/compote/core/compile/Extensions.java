package compote.core.compile;

import compote.api.spi.CompoteExtension;
import compote.core.Problem;
import compote.core.config.ModuleConfig;
import compote.core.config.ModuleConfig.Declaration;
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
import java.util.ServiceLoader;
import java.util.stream.Collectors;

/**
 * Finds the {@link CompoteExtension}s active in a module: those shipped with Compote whose
 * annotation module the module requires, then those it declares with {@code @Extension}, loaded
 * into a module layer of their own.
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
     * Loads the extensions declared with {@code @Extension}, in declaration order, from their
     * resolved artifacts. Modules Compote already holds, such as compote.api, are taken from
     * Compote, so that extensions and Compote share the same service interface.
     */
    public static List<CompoteExtension> declared(List<Declaration> declarations, List<ResolvedArtifact> artifacts,
                                                  Problems problems) {
        if (declarations.isEmpty()) {
            return List.of();
        }
        var jars = artifacts.stream().filter(artifact -> artifact.file() != null).toList();
        var parent = ShippedModule.compoteLayer();
        ModuleLayer layer;
        try {
            // Searched after the parent layer: a module Compote holds is never loaded twice.
            var finder = ModuleFinder.of(jars.stream().map(ResolvedArtifact::file).toArray(Path[]::new));
            var roots = jars.stream().map(ResolvedArtifact::moduleName).collect(Collectors.toSet());
            var configuration = parent.configuration().resolve(ModuleFinder.of(), finder, roots);
            layer = parent.defineModulesWithOneLoader(configuration, ClassLoader.getSystemClassLoader());
        } catch (FindException | ResolutionException | LayerInstantiationException e) {
            problems.add(Problem.error(declarations.getFirst().location(), "cannot load extensions: " + e.getMessage()));
            return List.of();
        }
        var byModule = ServiceLoader.load(layer, CompoteExtension.class).stream()
                .filter(provider -> provider.type().getModule().getLayer() == layer)
                .collect(Collectors.groupingBy(provider -> provider.type().getModule().getName()));
        var extensions = new ArrayList<CompoteExtension>();
        for (var declaration : declarations) {
            jars.stream()
                    .filter(jar -> jar.direct() && jar.coordinates().id().equals(declaration.coordinates().id()))
                    .forEach(jar -> extensions.addAll(provided(declaration, jar, byModule, problems)));
        }
        return extensions;
    }

    /** The extensions the declared jar provides; none is an error at the declaration. */
    private static List<CompoteExtension> provided(Declaration declaration, ResolvedArtifact jar,
                                                   Map<String, List<ServiceLoader.Provider<CompoteExtension>>> byModule,
                                                   Problems problems) {
        var providers = byModule.getOrDefault(jar.moduleName(), List.of());
        if (providers.isEmpty()) {
            problems.add(Problem.error(declaration.location(), declaration.coordinates() + " (module "
                    + jar.moduleName() + ") provides no " + CompoteExtension.class.getName()));
        }
        return providers.stream().map(ServiceLoader.Provider::get).toList();
    }
}
