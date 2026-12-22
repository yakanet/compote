package compote.comptime.evaluator;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.classfile.AttributedElement;
import java.lang.classfile.Attributes;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.FieldModel;
import java.lang.classfile.Instruction;
import java.lang.classfile.MethodModel;
import java.lang.classfile.Opcode;
import java.lang.classfile.instruction.FieldInstruction;
import java.lang.classfile.instruction.InvokeDynamicInstruction;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.constant.ConstantDescs;
import java.lang.constant.DirectMethodHandleDesc;
import java.lang.invoke.LambdaMetafactory;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.reflect.InvocationTargetException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;

/**
 * Evaluates the {@code @Comptime} members of a module and embeds their values, in a JVM of its
 * own started by {@code ComptimeEvaluation}, with the module's runtime module path.
 *
 * <p>Arguments: the classes directory, the module name, the report file, then the binary names
 * of the classes holding {@code @Comptime} members. The evaluator runs from the class path; the
 * packages of the module are opened to it. Each problem is a report line
 * {@code holder TAB member TAB message}, located by Compote from the member's declaration; the exit
 * code is 0 unless the evaluator itself fails.
 */
public final class Evaluator {

    static final String COMPTIME = "Lcompote/api/Comptime;";

    private final Path classes;
    private final Module module;
    private final List<String> report = new ArrayList<>();
    private final Map<String, ClassModel> models = new HashMap<>();
    private final Map<Swap.Target, Swap> swaps = new LinkedHashMap<>();

    private Evaluator(Path classes, Module module) {
        this.classes = classes;
        this.module = module;
    }

    static void main(String[] args) throws IOException {
        var module = ModuleLayer.boot().findModule(args[1])
                .orElseThrow(() -> new IllegalStateException("module not found: " + args[1]));
        var evaluator = new Evaluator(Path.of(args[0]), module);
        for (var binaryName : List.of(args).subList(3, args.length)) {
            evaluator.evaluate(binaryName);
        }
        evaluator.rewrite();
        Files.write(Path.of(args[2]), evaluator.report);
    }

    private void evaluate(String binaryName) {
        var model = model(binaryName);
        var type = Class.forName(module, binaryName);
        for (var method : model.methods()) {
            if (isComptime(method)) {
                var name = method.methodName().stringValue();
                var target = new Swap.Target(binaryName, name, method.methodType().stringValue());
                evaluate(new Member(binaryName, name), target, () -> invoke(type, method));
            }
        }
        for (var field : model.fields()) {
            if (isComptime(field)) {
                evaluateField(model, type, field);
            }
        }
    }

    private void evaluateField(ClassModel model, Class<?> type, FieldModel field) {
        var name = field.fieldName().stringValue();
        var member = new Member(type.getName(), name);
        implementation(model, name).ifPresentOrElse(
                target -> evaluate(member, target, () -> supplier(type, name).get()),
                () -> problem(member, "@Comptime field " + name + " is not initialized by a lambda, a reference to a"
                        + " static method without parameters, or an anonymous class of this module"));
    }

    private interface Computation {
        Object compute() throws Throwable;
    }

    /**
     * Computes the value of {@code target} once: a field referring to a {@code @Comptime} method
     * evaluated already has the same body, so the same value.
     */
    private void evaluate(Member member, Swap.Target target, Computation computation) {
        if (swaps.containsKey(target)) {
            return;
        }
        Object value;
        try {
            value = computation.compute();
        } catch (Throwable failure) {
            var cause = rootCause(failure);
            problem(member, "@Comptime " + member.name() + " failed: " + cause.getClass().getName() + ": " + cause.getMessage());
            return;
        }
        SupportedValues.problemWith(value, hostLookup(target.owner())).ifPresentOrElse(
                problem -> problem(member, problem),
                () -> swaps.put(target, new Swap(target, value, member)));
    }

    private void rewrite() throws IOException {
        var byOwner = new LinkedHashMap<String, List<Swap>>();
        swaps.values().forEach(swap -> byOwner.computeIfAbsent(swap.target().owner(), owner -> new ArrayList<>()).add(swap));
        for (var entry : byOwner.entrySet()) {
            var owner = entry.getKey();
            try {
                var bytes = Rewriter.rewrite(model(owner), entry.getValue());
                var errors = ClassFile.of().verify(bytes);
                if (errors.isEmpty()) {
                    Files.write(classFile(owner), bytes);
                } else {
                    problem(entry.getValue().getFirst().member(), "embedding @Comptime values in " + owner
                            + " gives invalid bytecode: " + errors.getFirst().getMessage());
                }
            } catch (IllegalArgumentException e) {
                reportUnwritable(owner, entry.getValue(), e);
            }
        }
    }

    /**
     * The class cannot be written: rewrite each value alone to name the members at fault, or, when
     * each fits alone, report the whole class on its first member.
     */
    private void reportUnwritable(String owner, List<Swap> swaps, IllegalArgumentException failure) {
        var reported = false;
        for (var swap : swaps) {
            try {
                Rewriter.rewrite(model(owner), List.of(swap));
            } catch (IllegalArgumentException e) {
                problem(swap.member(), "cannot embed @Comptime values in " + owner + ": " + e.getMessage());
                reported = true;
            }
        }
        if (!reported) {
            problem(swaps.getFirst().member(), "cannot embed all the @Comptime values of " + owner + " together: "
                    + failure.getMessage());
        }
    }

    /** The method computing the value of {@code field}, from the instruction building its {@code Supplier}. */
    private Optional<Swap.Target> implementation(ClassModel model, String field) {
        var initializer = model.methods().stream()
                .filter(method -> method.methodName().equalsString(ConstantDescs.CLASS_INIT_NAME))
                .findFirst()
                .flatMap(MethodModel::code);
        Instruction previous = null;
        for (var element : initializer.stream().flatMap(code -> code.elementStream()).toList()) {
            if (element instanceof FieldInstruction store && store.opcode() == Opcode.PUTSTATIC
                    && store.owner().equals(model.thisClass()) && store.name().equalsString(field)) {
                return implementationOf(previous);
            }
            if (element instanceof Instruction instruction) {
                previous = instruction;
            }
        }
        return Optional.empty();
    }

    /** The method holding the computation of the {@code Supplier} built by {@code instruction}. */
    private Optional<Swap.Target> implementationOf(Instruction instruction) {
        if (instruction instanceof InvokeDynamicInstruction lambda
                && lambda.bootstrapMethod().owner().descriptorString().equals(LambdaMetafactory.class.descriptorString())
                && lambda.bootstrapArgs().size() > 1
                && lambda.bootstrapArgs().get(1) instanceof DirectMethodHandleDesc target
                && (target.kind() == DirectMethodHandleDesc.Kind.STATIC
                        || target.kind() == DirectMethodHandleDesc.Kind.INTERFACE_STATIC)
                && target.invocationType().parameterCount() == 0) {
            var owner = target.owner().descriptorString();
            var binaryName = owner.substring(1, owner.length() - 1).replace('/', '.');
            if (Files.isRegularFile(classFile(binaryName))) {
                return Optional.of(new Swap.Target(binaryName, target.methodName(), target.lookupDescriptor()));
            }
        }
        if (instruction instanceof InvokeInstruction constructor && constructor.opcode() == Opcode.INVOKESPECIAL
                && constructor.name().equalsString(ConstantDescs.INIT_NAME)) {
            var owner = constructor.owner().asInternalName().replace('/', '.');
            if (Files.isRegularFile(classFile(owner))) {
                return model(owner).methods().stream()
                        .filter(method -> method.methodName().equalsString("get")
                                && method.methodTypeSymbol().parameterCount() == 0
                                && (method.flags().flagsMask() & ClassFile.ACC_BRIDGE) == 0)
                        .findFirst()
                        .map(method -> new Swap.Target(owner, "get", method.methodType().stringValue()));
            }
        }
        return Optional.empty();
    }

    /** The access of code in {@code owner}, where the value will be built. */
    private MethodHandles.Lookup hostLookup(String owner) {
        try {
            return MethodHandles.privateLookupIn(Class.forName(module, owner), MethodHandles.lookup());
        } catch (IllegalAccessException e) {
            throw new IllegalStateException("the evaluator cannot access " + owner, e);
        }
    }

    private static Object invoke(Class<?> type, MethodModel method) throws Throwable {
        var lookup = MethodHandles.privateLookupIn(type, MethodHandles.lookup());
        var handle = lookup.findStatic(type, method.methodName().stringValue(),
                MethodType.fromMethodDescriptorString(method.methodType().stringValue(), type.getClassLoader()));
        return handle.invoke();
    }

    private static Supplier<?> supplier(Class<?> type, String field) throws Throwable {
        var lookup = MethodHandles.privateLookupIn(type, MethodHandles.lookup());
        return (Supplier<?>) lookup.findStaticGetter(type, field, Supplier.class).invoke();
    }

    static boolean isComptime(AttributedElement element) {
        return element.findAttribute(Attributes.runtimeInvisibleAnnotations()).stream()
                .flatMap(attribute -> attribute.annotations().stream())
                .anyMatch(annotation -> annotation.className().equalsString(COMPTIME));
    }

    private static Throwable rootCause(Throwable failure) {
        var cause = failure;
        while ((cause instanceof ExceptionInInitializerError || cause instanceof InvocationTargetException)
                && cause.getCause() != null) {
            cause = cause.getCause();
        }
        return cause;
    }

    /** The class files are parsed once; they are only written once every value is computed. */
    private ClassModel model(String binaryName) {
        return models.computeIfAbsent(binaryName, name -> {
            try {
                return ClassFile.of().parse(classFile(name));
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        });
    }

    private Path classFile(String binaryName) {
        return classes.resolve(binaryName.replace('.', '/') + ".class");
    }

    private void problem(Member member, String message) {
        report.add(member.holder() + "\t" + member.name() + "\t" + message.replace('\n', ' ').replace('\t', ' '));
    }
}
