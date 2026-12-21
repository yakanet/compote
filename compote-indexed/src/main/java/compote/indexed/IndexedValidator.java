package compote.indexed;

import com.sun.source.util.TaskEvent;
import com.sun.source.util.TaskListener;
import com.sun.source.util.Trees;
import javax.annotation.processing.ProcessingEnvironment;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.TypeElement;
import javax.tools.Diagnostic;

/**
 * Checks each class once javac has analyzed it: an {@code @Indexed} class must be concrete,
 * since the index promises classes that can be instantiated.
 */
final class IndexedValidator implements TaskListener {

    private final Trees trees;

    IndexedValidator(ProcessingEnvironment environment) {
        this.trees = Trees.instance(environment);
    }

    @Override
    public void finished(TaskEvent event) {
        if (event.getKind() != TaskEvent.Kind.ANALYZE || event.getTypeElement() == null) {
            return;
        }
        TypeElement type = event.getTypeElement();
        if (type.getAnnotation(Indexed.class) != null && !isConcrete(type)) {
            trees.printMessage(Diagnostic.Kind.ERROR, "@Indexed classes must be concrete classes",
                    trees.getTree(type), event.getCompilationUnit());
        }
    }

    private static boolean isConcrete(TypeElement type) {
        return (type.getKind() == ElementKind.CLASS || type.getKind() == ElementKind.RECORD
                || type.getKind() == ElementKind.ENUM) && !type.getModifiers().contains(Modifier.ABSTRACT);
    }
}
