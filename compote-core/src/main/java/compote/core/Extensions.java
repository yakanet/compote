package compote.core;

import java.util.Comparator;
import java.util.List;
import java.util.ServiceLoader;
import javax.annotation.processing.Processor;

/**
 * The extensions shipped with Compote: annotation processors found on Compote's own module path.
 * An extension is active in a module that requires the extension's module, usually with
 * {@code requires static}, since its annotations are only needed at compile time.
 */
final class Extensions {

    /**
     * An available extension.
     *
     * @param module the module users require to activate it, put on the module path of the modules using it
     */
    record Extension(ShippedModule module, ServiceLoader.Provider<Processor> provider) {
    }

    private Extensions() {
    }

    static List<Extension> activeIn(ModuleConfig config) {
        return ServiceLoader.load(Processor.class, Extensions.class.getClassLoader()).stream()
                .map(provider -> new Extension(ShippedModule.of(provider.type()), provider))
                .filter(extension -> config.requirement(extension.module().name()).isPresent())
                .sorted(Comparator.comparing(extension -> extension.module().name()))
                .toList();
    }
}
