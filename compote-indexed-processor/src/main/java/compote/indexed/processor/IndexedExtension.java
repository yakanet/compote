package compote.indexed.processor;

import com.sun.source.util.Trees;
import compote.api.spi.Compilation;
import compote.api.spi.CompoteExtension;
import compote.indexed.Indexed;

/** Generates the index of {@code @Indexed} classes, then checks each one once analyzed. */
public final class IndexedExtension implements CompoteExtension {

    @Override
    public String annotationModule() {
        return Indexed.class.getModule().getName();
    }

    @Override
    public void install(Compilation compilation) {
        compilation.addProcessor(new IndexedProcessor());
        compilation.task().addTaskListener(new IndexedValidator(Trees.instance(compilation.task())));
    }
}
