package compote.core.compile;

import compote.api.Dependency;
import compote.api.spi.CompoteExtension;
import compote.core.Compote;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

/**
 * A module shipped with Compote, compote.api or the annotation module of an extension, taken
 * from the module layer Compote runs in.
 *
 * @param name     the module name
 * @param location the jar or directory holding it
 */
public record ShippedModule(String name, Path location) {

    /** compote.api, which projects compile against. */
    public static ShippedModule api() {
        return named(Dependency.class.getModule().getName());
    }

    /**
     * compote.api, then the annotation modules of {@code extensions} not listed yet. An annotation
     * module Compote does not ship, such as jakarta.inject, comes from the project's dependencies.
     */
    public static List<ShippedModule> withAnnotationsOf(List<CompoteExtension> extensions) {
        var annotations = extensions.stream().map(extension -> find(extension.annotationModule())).flatMap(Optional::stream);
        return Stream.concat(Stream.of(api()), annotations)
                .distinct()
                .toList();
    }

    public static ShippedModule named(String name) {
        return find(name).orElseThrow(() -> new IllegalStateException(
                Compote.NAME + " ships " + name + ", which is missing from its module path"));
    }

    private static Optional<ShippedModule> find(String name) {
        return compoteLayer().configuration().findModule(name).map(module -> new ShippedModule(name,
                Path.of(module.reference().location()
                        .orElseThrow(() -> new IllegalStateException("cannot locate the module " + name)))));
    }

    /** The layer holding Compote's own modules, and so the extensions shipped with it. */
    static ModuleLayer compoteLayer() {
        var layer = ShippedModule.class.getModule().getLayer();
        if (layer == null) {
            return ModuleLayer.boot();
        }
        return layer;
    }
}
