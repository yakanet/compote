package compote.comptime;

import com.sun.source.util.Trees;
import compote.api.Comptime;
import compote.api.spi.Compilation;
import compote.api.spi.CompoteExtension;

/** Checks {@code @Comptime} declarations while compiling, then evaluates and embeds them once compiled. */
public final class ComptimeExtension implements CompoteExtension {

    @Override
    public String annotationModule() {
        return Comptime.class.getModule().getName();
    }

    @Override
    public void install(Compilation compilation) {
        var processor = new ComptimeProcessor(Trees.instance(compilation.task()));
        compilation.addProcessor(processor);
        compilation.whenCompiled(module -> new ComptimeEvaluation(module, processor.declarations()).run());
    }
}
