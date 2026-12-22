package compote.core.compile;

import com.sun.source.util.JavacTask;
import com.sun.source.util.TaskEvent;
import com.sun.source.util.TaskListener;
import java.util.List;
import java.util.SortedSet;
import java.util.TreeSet;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.TypeElement;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.util.ElementFilter;
import javax.lang.model.util.Elements;
import javax.lang.model.util.Types;

/**
 * Collects, as javac analyzes them, the classes of the module that have a static main method
 * the {@code java} launcher of JDK 25 starts: {@code static void main(String[])} or
 * {@code static void main()}, not private; nested classes included. Instance main methods are
 * ignored.
 *
 * @param elements the task's elements
 * @param types    the task's types
 * @param classes  the binary names found
 */
record MainMethods(Elements elements, Types types, SortedSet<String> classes) implements TaskListener {

    MainMethods(JavacTask task) {
        this(task.getElements(), task.getTypes(), new TreeSet<>());
    }

    /** The classes found, sorted by binary name. */
    List<String> found() {
        return List.copyOf(classes);
    }

    @Override
    public void finished(TaskEvent event) {
        if (event.getKind() == TaskEvent.Kind.ANALYZE && event.getTypeElement() != null) {
            collect(event.getTypeElement());
        }
    }

    private void collect(TypeElement type) {
        if (ElementFilter.methodsIn(type.getEnclosedElements()).stream().anyMatch(this::isMain)) {
            classes.add(elements.getBinaryName(type).toString());
        }
        ElementFilter.typesIn(type.getEnclosedElements()).forEach(this::collect);
    }

    private boolean isMain(ExecutableElement method) {
        return method.getSimpleName().contentEquals("main")
                && method.getModifiers().contains(Modifier.STATIC)
                && !method.getModifiers().contains(Modifier.PRIVATE)
                && method.getReturnType().getKind() == TypeKind.VOID
                && hasMainParameters(method);
    }

    private boolean hasMainParameters(ExecutableElement method) {
        var parameters = method.getParameters();
        return parameters.isEmpty()
                || parameters.size() == 1 && types.isSameType(parameters.getFirst().asType(), stringArray());
    }

    private TypeMirror stringArray() {
        return types.getArrayType(elements.getTypeElement("java.lang.String").asType());
    }
}
