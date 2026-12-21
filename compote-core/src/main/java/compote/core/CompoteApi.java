package compote.core;

import compote.api.Dependency;
import java.net.URISyntaxException;
import java.nio.file.Path;
import java.security.CodeSource;

/** Locates the compote.api module, which projects compile against. */
final class CompoteApi {

    /** The module's name; by convention it is the name of its package. */
    static final String MODULE_NAME = Dependency.class.getPackageName();

    private CompoteApi() {
    }

    /** The jar or directory holding compote.api, whether it was loaded from the module path or the class path. */
    static Path location() {
        CodeSource source = Dependency.class.getProtectionDomain().getCodeSource();
        if (source == null) {
            throw new IllegalStateException("cannot locate the compote.api module");
        }
        try {
            return Path.of(source.getLocation().toURI());
        } catch (URISyntaxException e) {
            throw new IllegalStateException("cannot locate the compote.api module", e);
        }
    }
}
