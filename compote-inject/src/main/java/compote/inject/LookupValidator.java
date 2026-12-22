package compote.inject;

import com.sun.source.tree.MemberSelectTree;
import com.sun.source.tree.MethodInvocationTree;
import com.sun.source.util.TaskEvent;
import com.sun.source.util.TaskListener;
import com.sun.source.util.TreePath;
import com.sun.source.util.TreePathScanner;
import com.sun.source.util.Trees;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.TypeElement;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.util.Elements;
import javax.tools.Diagnostic;

/**
 * Checks each class once javac has analyzed it: a call to the container's {@code get} with a
 * class literal must name a type that exactly one unqualified bean is, so that a missing bean
 * is a compilation error rather than a failure at run time.
 */
record LookupValidator(Trees trees, Elements elements, InjectProcessor processor) implements TaskListener {

    @Override
    public void finished(TaskEvent event) {
        if (event.getKind() != TaskEvent.Kind.ANALYZE || event.getTypeElement() == null) {
            return;
        }
        var current = processor.container();
        if (current == null) {
            return;
        }
        var path = trees.getPath(event.getTypeElement());
        if (path == null) {
            return;
        }
        new TreePathScanner<Void, Void>() {
            @Override
            public Void visitMethodInvocation(MethodInvocationTree invocation, Void unused) {
                check(current, invocation, getCurrentPath());
                return super.visitMethodInvocation(invocation, unused);
            }
        }.scan(path, null);
    }

    private void check(Container current, MethodInvocationTree invocation, TreePath path) {
        if (invocation.getArguments().size() != 1
                || !(invocation.getArguments().getFirst() instanceof MemberSelectTree literal)
                || !literal.getIdentifier().contentEquals("class")
                || !(trees.getElement(path) instanceof ExecutableElement method)
                || !method.getSimpleName().contentEquals("get")
                || !(method.getEnclosingElement() instanceof TypeElement owner)
                || !owner.getQualifiedName().contentEquals(current.className())) {
            return;
        }
        var type = trees.getTypeMirror(new TreePath(path, literal.getExpression()));
        if (!(type instanceof DeclaredType declared)) {
            return;
        }
        var name = elements.getBinaryName((TypeElement) declared.asElement()).toString();
        var missing = current.missing(name);
        if (missing != null) {
            trees.printMessage(Diagnostic.Kind.ERROR, missing, literal, path.getCompilationUnit());
        }
    }
}
