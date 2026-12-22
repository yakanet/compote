package compote.api.spi;

import com.sun.source.util.JavacTask;
import java.util.function.Consumer;
import javax.annotation.processing.Processor;

/** The compilation of one module, as seen by the extensions active in it. */
public interface Compilation {

    /** The name of the module being compiled. */
    String moduleName();

    /**
     * The javac task, not started yet: add task listeners to it, or get {@code Trees} from it.
     * Processors are added with {@link #addProcessor}, since the task accepts a single list.
     */
    JavacTask task();

    /** Runs {@code processor} in this compilation, after the processors added before it. */
    void addProcessor(Processor processor);

    /** Runs {@code action} once javac has compiled the module without error, in the order added. */
    void whenCompiled(Consumer<CompiledModule> action);
}
