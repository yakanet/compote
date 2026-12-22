package compote.inject;

import com.sun.source.util.Trees;
import compote.api.spi.Compilation;
import compote.api.spi.CompoteExtension;

/**
 * Generates the dependency injection container of every module that requires jakarta.inject,
 * then checks each lookup of a bean by a class literal once javac has analyzed it.
 */
public final class InjectExtension implements CompoteExtension {

    @Override
    public String annotationModule() {
        return "jakarta.inject";
    }

    @Override
    public void install(Compilation compilation) {
        var processor = new InjectProcessor(compilation.moduleName());
        compilation.addProcessor(processor);
        compilation.task().addTaskListener(new LookupValidator(Trees.instance(compilation.task()),
                compilation.task().getElements(), processor));
    }
}
