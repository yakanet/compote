package compote.core;

import compote.api.Dependency;
import java.lang.module.ModuleFinder;
import java.lang.module.ModuleReference;
import java.net.URISyntaxException;
import java.nio.file.Path;
import java.security.CodeSource;

/**
 * A module shipped with Compote, compote.api or an extension, taken from where Compote itself
 * was loaded.
 *
 * @param name     the module name, as its descriptor declares it
 * @param location the jar or directory holding it
 */
record ShippedModule(String name, Path location) {

    /** compote.api, which projects compile against. */
    static ShippedModule api() {
        return of(Dependency.class);
    }

    /** The module holding {@code type}, whether it was loaded from the module path or the class path. */
    static ShippedModule of(Class<?> type) {
        Path location = locationOf(type);
        if (type.getModule().isNamed()) {
            return new ShippedModule(type.getModule().getName(), location);
        }
        String name = ModuleFinder.of(location).findAll().stream()
                .map(ModuleReference::descriptor)
                .map(descriptor -> descriptor.name())
                .findFirst()
                .orElseThrow(() -> new IllegalStateException(location + " holds no module"));
        return new ShippedModule(name, location);
    }

    private static Path locationOf(Class<?> type) {
        CodeSource source = type.getProtectionDomain().getCodeSource();
        if (source == null) {
            throw new IllegalStateException("cannot locate the code of " + type.getName());
        }
        try {
            return Path.of(source.getLocation().toURI());
        } catch (URISyntaxException e) {
            throw new IllegalStateException("cannot locate the code of " + type.getName(), e);
        }
    }
}
