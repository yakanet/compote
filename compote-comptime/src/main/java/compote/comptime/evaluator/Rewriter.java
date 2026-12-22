package compote.comptime.evaluator;

import java.lang.classfile.Annotation;
import java.lang.classfile.ClassBuilder;
import java.lang.classfile.ClassElement;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.ClassTransform;
import java.lang.classfile.CodeBuilder;
import java.lang.classfile.CodeModel;
import java.lang.classfile.FieldModel;
import java.lang.classfile.MethodModel;
import java.lang.classfile.MethodTransform;
import java.lang.classfile.TypeKind;
import java.lang.classfile.attribute.RuntimeInvisibleAnnotationsAttribute;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.DirectMethodHandleDesc;
import java.lang.constant.DynamicConstantDesc;
import java.lang.constant.MethodHandleDesc;
import java.lang.constant.MethodTypeDesc;
import java.lang.reflect.Array;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Rewrites one class: each swapped method returns its value, {@code @Comptime} annotations are
 * removed, and every array value gets a private bootstrap method building it once, loaded through
 * a dynamic constant so that each call returns the same instance.
 */
final class Rewriter {

    private static final MethodTypeDesc BOOTSTRAP_TYPE = MethodTypeDesc.of(ConstantDescs.CD_Object,
            ConstantDescs.CD_MethodHandles_Lookup, ConstantDescs.CD_String, ConstantDescs.CD_Class);
    private static final Map<Class<?>, Class<?>> BOXES = Map.of(
            Boolean.class, boolean.class, Byte.class, byte.class, Short.class, short.class, Character.class, char.class,
            Integer.class, int.class, Long.class, long.class, Float.class, float.class, Double.class, double.class);

    /** An array value and the bootstrap method that builds it. */
    private record Bootstrap(String name, Object array) {
    }

    private final ClassDesc host;
    private final List<Bootstrap> bootstraps = new ArrayList<>();

    private Rewriter(ClassDesc host) {
        this.host = host;
    }

    static byte[] rewrite(ClassModel model, List<Swap> swaps) {
        var bySignature = swaps.stream().collect(Collectors.toMap(
                swap -> swap.target().name() + swap.target().descriptor(), Function.identity()));
        var rewriter = new Rewriter(model.thisClass().asSymbol());
        ClassTransform transform = (builder, element) -> rewriter.rewrite(builder, element, bySignature);
        return ClassFile.of().transformClass(model, transform.andThen(ClassTransform.endHandler(builder -> {
            for (var bootstrap : rewriter.bootstraps) {
                builder.withMethodBody(bootstrap.name(), BOOTSTRAP_TYPE,
                        ClassFile.ACC_PRIVATE | ClassFile.ACC_STATIC | ClassFile.ACC_SYNTHETIC,
                        code -> rewriter.newArray(code, bootstrap.array()).areturn());
            }
        })));
    }

    private void rewrite(ClassBuilder builder, ClassElement element, Map<String, Swap> bySignature) {
        switch (element) {
            case MethodModel method -> {
                var swap = bySignature.get(method.methodName().stringValue() + method.methodType().stringValue());
                MethodTransform withoutComptime = (methodBuilder, methodElement) ->
                        withoutComptime(methodElement, methodBuilder::with);
                if (swap == null) {
                    builder.transformMethod(method, withoutComptime);
                } else {
                    builder.transformMethod(method, MethodTransform.dropping(CodeModel.class::isInstance)
                            .andThen(withoutComptime)
                            .andThen(MethodTransform.endHandler(methodBuilder -> methodBuilder.withCode(code -> returnValue(code, swap)))));
                }
            }
            case FieldModel field -> builder.transformField(field,
                    (fieldBuilder, fieldElement) -> withoutComptime(fieldElement, fieldBuilder::with));
            default -> builder.with(element);
        }
    }

    /** Passes {@code element} on, without the {@code @Comptime} annotation. */
    private static <E> void withoutComptime(E element, Consumer<E> next) {
        if (!(element instanceof RuntimeInvisibleAnnotationsAttribute annotations)) {
            next.accept(element);
            return;
        }
        List<Annotation> kept = annotations.annotations().stream()
                .filter(annotation -> !annotation.className().equalsString(Evaluator.COMPTIME))
                .toList();
        if (!kept.isEmpty()) {
            @SuppressWarnings("unchecked")
            var attribute = (E) RuntimeInvisibleAnnotationsAttribute.of(kept);
            next.accept(attribute);
        }
    }

    private void returnValue(CodeBuilder code, Swap swap) {
        var returnType = MethodTypeDesc.ofDescriptor(swap.target().descriptor()).returnType();
        var kind = TypeKind.from(returnType);
        if (kind == TypeKind.REFERENCE) {
            loadReference(code, swap.value());
        } else {
            code.loadConstant(primitive(swap.value()));
        }
        code.return_(kind);
    }

    /** A primitive or a box as the constant {@code ldc} loads: {@code int} for the small types. */
    private static ConstantDesc primitive(Object value) {
        return switch (value) {
            case Boolean flag when flag -> 1;
            case Boolean flag -> 0;
            case Character character -> (int) character;
            case Byte number -> (int) number;
            case Short number -> (int) number;
            case Integer number -> number;
            case Long number -> number;
            case Float number -> number;
            case Double number -> number;
            default -> throw new IllegalStateException("not a primitive: " + value);
        };
    }

    private CodeBuilder loadReference(CodeBuilder code, Object value) {
        switch (value) {
            case null -> code.aconst_null();
            case String text -> code.ldc(text);
            case Class<?> type -> code.loadConstant(describe(type));
            case Enum<?> constant -> code.loadConstant(constant.describeConstable().orElseThrow());
            case Object box when BOXES.containsKey(box.getClass()) -> {
                var boxType = describe(box.getClass());
                code.loadConstant(primitive(box)).invokestatic(boxType, "valueOf",
                        MethodTypeDesc.of(boxType, describe(BOXES.get(box.getClass()))));
            }
            case Object array when array.getClass().isArray() -> code.ldc(arrayConstant(array));
            default -> throw new IllegalStateException("checked by SupportedValues: " + value.getClass().getName());
        }
        return code;
    }

    private DynamicConstantDesc<Object> arrayConstant(Object array) {
        var name = "comptime$" + bootstraps.size();
        bootstraps.add(new Bootstrap(name, array));
        MethodHandleDesc bootstrap = MethodHandleDesc.ofMethod(DirectMethodHandleDesc.Kind.STATIC, host, name, BOOTSTRAP_TYPE);
        return DynamicConstantDesc.ofNamed((DirectMethodHandleDesc) bootstrap, ConstantDescs.DEFAULT_NAME,
                describe(array.getClass()));
    }

    /** Builds {@code array} on the stack, element by element. */
    private CodeBuilder newArray(CodeBuilder code, Object array) {
        var component = array.getClass().getComponentType();
        var length = Array.getLength(array);
        code.loadConstant(length);
        var kind = TypeKind.from(describe(component));
        if (kind == TypeKind.REFERENCE) {
            code.anewarray(describe(component));
        } else {
            code.newarray(kind);
        }
        for (var index = 0; index < length; index++) {
            var element = Array.get(array, index);
            code.dup().loadConstant(index);
            if (kind == TypeKind.REFERENCE && element != null && element.getClass().isArray()) {
                newArray(code, element);
            } else if (kind == TypeKind.REFERENCE) {
                loadReference(code, element);
            } else {
                code.loadConstant(primitive(element));
            }
            code.arrayStore(kind);
        }
        return code;
    }

    /** Every class reaching here was checked by {@link SupportedValues}, so it has a name in a class file. */
    private static ClassDesc describe(Class<?> type) {
        return type.describeConstable().orElseThrow();
    }
}
