package compote.core.compile;

import com.sun.source.util.TaskEvent;
import com.sun.source.util.TaskListener;
import compote.core.internal.FileTrees;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.SortedMap;
import java.util.TreeMap;
import javax.lang.model.util.Elements;

/**
 * Collects, as javac writes them, the top-level classes compiled from the project's own source
 * files, to tell apart the classes nobody wrote: those extensions generate as bytecode, or from
 * sources they generate. An IDE sees the project's sources, but those only as class files.
 *
 * @param elements the task's elements
 * @param sources  the project's source files, absolute and normalized
 * @param names    the binary names of the top-level classes compiled from them
 */
record SourceClasses(Elements elements, Set<Path> sources, Set<String> names) implements TaskListener {

    SourceClasses(Elements elements, List<Path> sources) {
        this(elements, Set.copyOf(sources.stream().map(source -> source.toAbsolutePath().normalize()).toList()),
                new HashSet<>());
    }

    @Override
    public void finished(TaskEvent event) {
        if (event.getKind() == TaskEvent.Kind.GENERATE && event.getTypeElement() != null && isProjectSource(event)) {
            names.add(elements.getBinaryName(event.getTypeElement()).toString());
        }
    }

    private boolean isProjectSource(TaskEvent event) {
        var uri = event.getSourceFile().toUri();
        return uri.getScheme().equals("file") && sources.contains(Path.of(uri).normalize());
    }

    /** The class files below {@code classes} that come from no project source, keyed by their path there. */
    SortedMap<String, Path> generated(Path classes) {
        var generated = new TreeMap<>(FileTrees.files(classes));
        generated.keySet().removeIf(file -> !file.endsWith(".class") || file.equals("module-info.class")
                || fromSource(file.substring(0, file.length() - ".class".length()).replace('/', '.')));
        return generated;
    }

    /** Whether {@code binaryName} is a class compiled from a project source, or nested in one at any depth. */
    private boolean fromSource(String binaryName) {
        if (names.contains(binaryName)) {
            return true;
        }
        var simpleName = binaryName.lastIndexOf('.') + 1;
        for (var dollar = binaryName.indexOf('$', simpleName); dollar > 0; dollar = binaryName.indexOf('$', dollar + 1)) {
            if (names.contains(binaryName.substring(0, dollar))) {
                return true;
            }
        }
        return false;
    }
}
