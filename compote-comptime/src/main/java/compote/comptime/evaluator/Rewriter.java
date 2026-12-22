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
import java.lang.invoke.MethodType;
import java.lang.reflect.Array;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Rewrites one class: each swapped method returns its value, {@code @Comptime} annotations are
 * removed, and every value built from parts (array, collection, record) gets a private bootstrap
 * method building it once, loaded through a dynamic constant so that each call returns the same
 * instance.
 */
final class Rewriter {

    private static final MethodTypeDesc BOOTSTRAP_TYPE = MethodTypeDesc.of(ConstantDescs.CD_Object,
            ConstantDescs.CD_MethodHandles_Lookup, ConstantDescs.CD_String, ConstantDescs.CD_Class);
    private static final ClassDesc LIST = ClassDesc.of("java.util.List");
    private static final ClassDesc SET = ClassDesc.of("java.util.Set");
    private static final ClassDesc MAP = ClassDesc.of("java.util.Map");
    private static final ClassDesc ENTRY = ClassDesc.of("java.util.Map$Entry");
    private static final ClassDesc OBJECTS = ConstantDescs.CD_Object.arrayType();
    private static final ClassDesc BYTES = ConstantDescs.CD_byte.arrayType();
    private static final ClassDesc BYTE_BUFFER = ClassDesc.of("java.nio.ByteBuffer");
    private static final ClassDesc CHAR_SEQUENCE = ClassDesc.of("java.lang.CharSequence");

    /** A value built from parts and the bootstrap method that builds it. */
    private record Bootstrap(String name, Object value) {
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
                        code -> rewriter.build(code, bootstrap.value()).areturn());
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
            load(code, swap.value());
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

    /**
     * Loads a returned value: scalars directly, anything built from parts through a dynamic
     * constant, resolved once, so that every call returns the same instance.
     */
    private void load(CodeBuilder code, Object value) {
        if (isScalar(value)) {
            loadScalar(code, value);
            return;
        }
        var name = "comptime$" + bootstraps.size();
        bootstraps.add(new Bootstrap(name, value));
        var bootstrap = MethodHandleDesc.ofMethod(DirectMethodHandleDesc.Kind.STATIC, host, name, BOOTSTRAP_TYPE);
        code.ldc(DynamicConstantDesc.ofNamed(bootstrap, ConstantDescs.DEFAULT_NAME, constantType(value)));
    }

    private static boolean isScalar(Object value) {
        return value == null || SupportedValues.isScalar(value);
    }

    private void loadScalar(CodeBuilder code, Object value) {
        switch (value) {
            case null -> code.aconst_null();
            case String text -> code.ldc(text);
            case Class<?> type -> code.loadConstant(describe(type));
            case Enum<?> constant -> code.loadConstant(constant.describeConstable().orElseThrow());
            default -> {
                var box = value.getClass();
                var primitiveType = MethodType.methodType(box).unwrap().returnType();
                code.loadConstant(primitive(value)).invokestatic(describe(box), "valueOf",
                        MethodTypeDesc.of(describe(box), describe(primitiveType)));
            }
        }
    }

    /** The type the dynamic constant declares: the interface for collections, as the factories promise no more. */
    private static ClassDesc constantType(Object value) {
        return switch (value) {
            case List<?> list -> LIST;
            case Set<?> set -> SET;
            case Map<?, ?> map -> MAP;
            default -> describe(value.getClass());
        };
    }

    /** Builds {@code value} on the stack; parts are built in place, not through constants of their own. */
    private CodeBuilder build(CodeBuilder code, Object value) {
        switch (value) {
            case null -> code.aconst_null();
            case Object scalar when isScalar(scalar) -> loadScalar(code, scalar);
            case Record record -> {
                var type = describe(record.getClass());
                var components = record.getClass().getRecordComponents();
                var values = SupportedValues.components(record);
                code.new_(type).dup();
                for (var index = 0; index < components.length; index++) {
                    buildElement(code, components[index].getType(), values.get(index));
                }
                var parameters = Arrays.stream(components).map(component -> describe(component.getType())).toList();
                code.invokespecial(type, ConstantDescs.INIT_NAME, MethodTypeDesc.of(ConstantDescs.CD_void, parameters));
            }
            case List<?> list -> buildObjects(code, list).invokestatic(LIST, "of", MethodTypeDesc.of(LIST, OBJECTS), true);
            case Set<?> set -> buildObjects(code, SupportedValues.canonicalOrder(set))
                    .invokestatic(SET, "of", MethodTypeDesc.of(SET, OBJECTS), true);
            case Map<?, ?> map -> buildEntries(code, map)
                    .invokestatic(MAP, "ofEntries", MethodTypeDesc.of(MAP, ENTRY.arrayType()), true);
            default -> buildArray(code, value);
        }
        return code;
    }

    private CodeBuilder buildObjects(CodeBuilder code, Collection<?> elements) {
        code.loadConstant(elements.size()).anewarray(ConstantDescs.CD_Object);
        var index = 0;
        for (var element : elements) {
            code.dup().loadConstant(index++);
            build(code, element).aastore();
        }
        return code;
    }

    private CodeBuilder buildEntries(CodeBuilder code, Map<?, ?> map) {
        var keys = SupportedValues.canonicalOrder(map.keySet());
        code.loadConstant(keys.size()).anewarray(ENTRY);
        for (var index = 0; index < keys.size(); index++) {
            code.dup().loadConstant(index);
            build(code, keys.get(index));
            build(code, map.get(keys.get(index)));
            code.invokestatic(MAP, "entry", MethodTypeDesc.of(ENTRY, ConstantDescs.CD_Object, ConstantDescs.CD_Object), true)
                    .aastore();
        }
        return code;
    }

    /** Builds a part declared of {@code type}: a primitive is a constant, without a box. */
    private void buildElement(CodeBuilder code, Class<?> type, Object value) {
        if (type.isPrimitive()) {
            code.loadConstant(primitive(value));
        } else {
            build(code, value);
        }
    }

    /**
     * Builds an array. A primitive array other than {@code boolean[]} is decoded from string
     * constants, so that its size is not bound by the 64 KiB of code a method may hold.
     */
    private CodeBuilder buildArray(CodeBuilder code, Object array) {
        var component = array.getClass().getComponentType();
        var length = Array.getLength(array);
        if (component.isPrimitive() && component != boolean.class) {
            return decodeArray(code, array, component, length);
        }
        var kind = TypeKind.from(describe(component));
        code.loadConstant(length);
        if (kind == TypeKind.REFERENCE) {
            code.anewarray(describe(component));
        } else {
            code.newarray(kind);
        }
        for (var index = 0; index < length; index++) {
            code.dup().loadConstant(index);
            buildElement(code, component, Array.get(array, index));
            code.arrayStore(kind);
        }
        return code;
    }

    /**
     * {@code new T[length]} filled from the big-endian bytes of {@code array}, held by string
     * constants of one char per byte, joined:
     * {@code ByteBuffer.wrap(String.join("", chunks).getBytes(ISO_8859_1)).asTBuffer().get(result)}.
     */
    private CodeBuilder decodeArray(CodeBuilder code, Object array, Class<?> component, int length) {
        var chunks = PrimitiveArrays.latin1Chunks(PrimitiveArrays.bytes(array));
        if (chunks.size() == 1) {
            code.ldc(chunks.getFirst());
        } else {
            code.ldc("").loadConstant(chunks.size()).anewarray(CHAR_SEQUENCE);
            for (var index = 0; index < chunks.size(); index++) {
                code.dup().loadConstant(index).ldc(chunks.get(index)).aastore();
            }
            code.invokestatic(ConstantDescs.CD_String, "join",
                    MethodTypeDesc.of(ConstantDescs.CD_String, CHAR_SEQUENCE, CHAR_SEQUENCE.arrayType()));
        }
        var charset = ClassDesc.of("java.nio.charset.Charset");
        code.getstatic(ClassDesc.of("java.nio.charset.StandardCharsets"), "ISO_8859_1", charset)
                .invokevirtual(ConstantDescs.CD_String, "getBytes", MethodTypeDesc.of(BYTES, charset));
        if (component == byte.class) {
            return code;
        }
        var bufferName = PrimitiveArrays.bufferName(component);
        var bufferType = ClassDesc.of("java.nio." + bufferName);
        var arrayType = describe(array.getClass());
        code.invokestatic(BYTE_BUFFER, "wrap", MethodTypeDesc.of(BYTE_BUFFER, BYTES))
                .invokevirtual(BYTE_BUFFER, "as" + bufferName, MethodTypeDesc.of(bufferType))
                .loadConstant(length)
                .newarray(TypeKind.from(describe(component)))
                .dup_x1()
                .invokevirtual(bufferType, "get", MethodTypeDesc.of(bufferType, arrayType))
                .pop();
        return code;
    }

    /** Every class reaching here was checked by {@link SupportedValues}, so it has a name in a class file. */
    private static ClassDesc describe(Class<?> type) {
        return type.describeConstable().orElseThrow();
    }
}
