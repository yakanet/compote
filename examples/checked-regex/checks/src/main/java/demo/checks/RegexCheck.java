package demo.checks;

import com.sun.source.tree.BinaryTree;
import com.sun.source.tree.ExpressionTree;
import com.sun.source.tree.LiteralTree;
import com.sun.source.tree.MethodInvocationTree;
import com.sun.source.tree.ParenthesizedTree;
import com.sun.source.tree.Tree;
import com.sun.source.util.TaskEvent;
import com.sun.source.util.TaskListener;
import com.sun.source.util.TreePath;
import com.sun.source.util.TreePathScanner;
import com.sun.source.util.Trees;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.VariableElement;
import javax.tools.Diagnostic;

/**
 * Checks each class once javac has analyzed it: a regular expression given as a constant to one
 * of {@link #REGEX_METHODS} must compile, or the build fails at the argument, instead of the
 * program at runtime.
 *
 * <p>A constant is a literal, a constant variable, or {@code +} and {@code |} of constants, so a
 * pattern assembled from {@code static final} parts is checked whole, with its constant flags.
 * That is the part of what javac folds that regular expressions use; any other argument is left
 * alone, as if only known at runtime.
 */
record RegexCheck(Trees trees) implements TaskListener {

    /** The methods whose first parameter is a regular expression, by the class declaring them. */
    private static final Map<String, Set<String>> REGEX_METHODS = Map.of(
            "java.util.regex.Pattern", Set.of("compile", "matches"),
            "java.lang.String", Set.of("matches", "replaceAll", "replaceFirst", "split", "splitWithDelimiters"));

    @Override
    public void finished(TaskEvent event) {
        if (event.getKind() != TaskEvent.Kind.ANALYZE || event.getTypeElement() == null) {
            return;
        }
        var path = trees.getPath(event.getTypeElement());
        if (path != null) {
            new Calls().scan(path, null);
        }
    }

    /** Visits every method call of one top-level class, nested and local classes included. */
    private final class Calls extends TreePathScanner<Void, Void> {

        @Override
        public Void visitMethodInvocation(MethodInvocationTree call, Void unused) {
            if (trees.getElement(getCurrentPath()) instanceof ExecutableElement method && takesRegex(method)) {
                check(call, method);
            }
            return super.visitMethodInvocation(call, unused);
        }

        private void check(MethodInvocationTree call, ExecutableElement method) {
            var regex = call.getArguments().getFirst();
            Object flags = 0;
            if (hasFlags(method)) {
                flags = constant(call.getArguments().get(1));
            }
            if (constant(regex) instanceof String pattern && flags instanceof Integer constantFlags) {
                try {
                    Pattern.compile(pattern, constantFlags);
                } catch (PatternSyntaxException e) {
                    trees.printMessage(Diagnostic.Kind.ERROR, "invalid regular expression \"" + pattern + "\": "
                            + e.getDescription() + " at index " + e.getIndex(), regex,
                            getCurrentPath().getCompilationUnit());
                }
            }
        }

        /** The value of {@code expression} if it is a constant, as defined above, otherwise null. */
        private Object constant(ExpressionTree expression) {
            return switch (expression) {
                case LiteralTree literal -> literal.getValue();
                case ParenthesizedTree parenthesized -> constant(parenthesized.getExpression());
                case BinaryTree binary -> combine(binary.getKind(), constant(binary.getLeftOperand()),
                        constant(binary.getRightOperand()));
                default -> constantVariable(expression);
            };
        }

        private Object constantVariable(ExpressionTree expression) {
            if (trees.getElement(new TreePath(getCurrentPath(), expression)) instanceof VariableElement variable) {
                return variable.getConstantValue();
            }
            return null;
        }
    }

    private static Object combine(Tree.Kind operator, Object left, Object right) {
        if (operator == Tree.Kind.PLUS && left != null && right != null
                && (left instanceof String || right instanceof String)) {
            return String.valueOf(left) + right;
        }
        if (operator == Tree.Kind.OR && left instanceof Integer l && right instanceof Integer r) {
            return l | r;
        }
        return null;
    }

    private static boolean takesRegex(ExecutableElement method) {
        return REGEX_METHODS.getOrDefault(owner(method), Set.of()).contains(method.getSimpleName().toString());
    }

    /** {@code Pattern.compile(regex, flags)}: the only method checked whose second parameter is not a text. */
    private static boolean hasFlags(ExecutableElement method) {
        return owner(method).equals("java.util.regex.Pattern") && method.getSimpleName().contentEquals("compile")
                && method.getParameters().size() == 2;
    }

    private static String owner(ExecutableElement method) {
        return ((TypeElement) method.getEnclosingElement()).getQualifiedName().toString();
    }
}
