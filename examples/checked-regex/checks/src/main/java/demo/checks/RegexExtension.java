package demo.checks;

import com.sun.source.util.Trees;
import compote.api.spi.Compilation;
import compote.api.spi.CompoteExtension;

/** Adds {@link RegexCheck} to the compilation of each module declaring {@code @Extension("demo.checks")}. */
public final class RegexExtension implements CompoteExtension {

    /**
     * Compote reads this only for the extensions it ships, which a {@code requires} of this module
     * activates; an extension declared with {@code @Extension}, as this one, is active where it is
     * declared, whatever it returns. This one acts on calls, not on annotations of its own.
     */
    @Override
    public String annotationModule() {
        return "demo.checks";
    }

    @Override
    public void install(Compilation compilation) {
        compilation.task().addTaskListener(new RegexCheck(Trees.instance(compilation.task())));
    }
}
