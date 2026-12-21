package compote.core;

import compote.api.Dependency;
import java.nio.file.Path;

/**
 * A module shipped with Compote, compote.api or the annotation module of an extension, taken
 * from the module layer Compote runs in.
 *
 * @param name     the module name
 * @param location the jar or directory holding it
 */
record ShippedModule(String name, Path location) {

    /** compote.api, which projects compile against. */
    static ShippedModule api() {
        return named(Dependency.class.getModule().getName());
    }

    static ShippedModule named(String name) {
        var module = compoteLayer().configuration().findModule(name)
                .orElseThrow(() -> new IllegalStateException(
                        Compote.NAME + " ships " + name + ", which is missing from its module path"));
        var location = module.reference().location()
                .orElseThrow(() -> new IllegalStateException("cannot locate the module " + name));
        return new ShippedModule(name, Path.of(location));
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
