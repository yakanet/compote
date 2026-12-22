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
import java.lang.classfile.Opcode;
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
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.stream.IntStream;
import java.util.stream.Collectors;

/**
 * Rewrites one class: each swapped method returns its value, {@code @Comptime} annotations are
 * removed, and every value built from parts (array, collection, record) gets a private bootstrap
 * method building it once, loaded through a dynamic constant so that each call returns the same
 * instance.
 *
 * <p>A method holds at most 64 KiB of code, so the size of the code building each part is bounded
 * from above: a large part is built by a private method of its own, and a large array is filled
 * by several.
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

    /** Bytes of code of an instruction with an operand, at most: {@code ldc_w}, {@code invokestatic}, {@code new}. */
    private static final int INSTRUCTION = Opcode.LDC_W.sizeIfFixed();
    /** Bytes of code storing into an array on the stack, besides the value: {@code dup}, the index, the store. */
    private static final int STORE = Opcode.DUP.sizeIfFixed() + Opcode.SIPUSH.sizeIfFixed() + Opcode.AASTORE.sizeIfFixed();
    /** Bytes of code decoding a primitive array, besides its chunks: the 13 instructions of {@link #decodeArray}. */
    private static final int DECODE = 13 * INSTRUCTION;
    /**
     * Bytes of code a part may take where it is used; a larger part is built by a method of its
     * own. A record has at most 255 components, so its code stays far below 64 KiB.
     */
    private static final int PART_LIMIT = 128;
    /** Bytes of code filling an array in one method; beyond, the stores go to methods of their own. */
    private static final int FILL_LIMIT = 32_768;
    /** Entries of a constant pool, at most: its indexes are unsigned 16-bit numbers, from 1. */
    private static final int MAX_CONSTANTS = 65_535;

    /** A private static method added to the class: a bootstrap, or code building a part of a value. */
    private record Helper(String name, MethodTypeDesc type, Consumer<CodeBuilder> body) {
    }

    /** One store into an array: its index, the code pushing the value, and the size of the whole. */
    private record Store(int index, Consumer<CodeBuilder> value, int size) {

        /** Stores into the array that {@code array} pushes. */
        void emit(CodeBuilder code, Consumer<CodeBuilder> array, TypeKind kind) {
            array.accept(code);
            code.loadConstant(index);
            value.accept(code);
            code.arrayStore(kind);
        }
    }

    /** A value pushed where {@code type} is declared: a record component, an element, a key. */
    private record Part(Class<?> type, Object value) {
    }

    private final ClassDesc host;
    private final List<Helper> helpers = new ArrayList<>();
    private final Map<Object, Integer> sizes = new IdentityHashMap<>();
    private final Map<Record, List<Part>> recordParts = new IdentityHashMap<>();

    private Rewriter(ClassDesc host) {
        this.host = host;
    }

    static byte[] rewrite(ClassModel model, List<Swap> swaps) {
        var bySignature = swaps.stream().collect(Collectors.toMap(
                swap -> swap.target().name() + swap.target().descriptor(), Function.identity()));
        var rewriter = new Rewriter(model.thisClass().asSymbol());
        ClassTransform transform = (builder, element) -> rewriter.rewrite(builder, element, bySignature);
        return ClassFile.of().transformClass(model, transform.andThen(ClassTransform.endHandler(builder -> {
            // A helper's body may add helpers: the list grows while it is written.
            for (var index = 0; index < rewriter.helpers.size(); index++) {
                var helper = rewriter.helpers.get(index);
                builder.withMethodBody(helper.name(), helper.type(),
                        ClassFile.ACC_PRIVATE | ClassFile.ACC_STATIC | ClassFile.ACC_SYNTHETIC, code -> {
                            helper.body().accept(code);
                            requireConstantsFit(builder.constantPool().size());
                        });
            }
        })));
    }

    /**
     * Fails before the method is written: past 65535 constants, the ClassFile API writes truncated
     * indexes and only fails later, with a dump of the code as message.
     */
    private static void requireConstantsFit(int constants) {
        if (constants > MAX_CONSTANTS) {
            throw new IllegalArgumentException("a class file holds at most " + MAX_CONSTANTS
                    + " constants, these values need more");
        }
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
        var name = methodBuilding(BOOTSTRAP_TYPE, value);
        var bootstrap = MethodHandleDesc.ofMethod(DirectMethodHandleDesc.Kind.STATIC, host, name, BOOTSTRAP_TYPE);
        code.ldc(DynamicConstantDesc.ofNamed(bootstrap, ConstantDescs.DEFAULT_NAME, constantType(value)));
    }

    private String helper(MethodTypeDesc type, Consumer<CodeBuilder> body) {
        var name = "comptime$" + helpers.size();
        helpers.add(new Helper(name, type, body));
        return name;
    }

    /** A method returning {@code value}, built once by each call. */
    private String methodBuilding(MethodTypeDesc type, Object value) {
        return helper(type, code -> build(code, value).areturn());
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
                var parts = parts(record);
                code.new_(type).dup();
                parts.forEach(part -> part(code, part));
                var parameters = parts.stream().map(part -> describe(part.type())).toList();
                code.invokespecial(type, ConstantDescs.INIT_NAME, MethodTypeDesc.of(ConstantDescs.CD_void, parameters));
            }
            case List<?> list -> fill(code.loadConstant(list.size()).anewarray(ConstantDescs.CD_Object), OBJECTS, stores(list))
                    .invokestatic(LIST, "of", MethodTypeDesc.of(LIST, OBJECTS), true);
            case Set<?> set -> fill(code.loadConstant(set.size()).anewarray(ConstantDescs.CD_Object), OBJECTS, stores(set))
                    .invokestatic(SET, "of", MethodTypeDesc.of(SET, OBJECTS), true);
            case Map<?, ?> map -> fill(code.loadConstant(map.size()).anewarray(ENTRY), ENTRY.arrayType(), stores(map))
                    .invokestatic(MAP, "ofEntries", MethodTypeDesc.of(MAP, ENTRY.arrayType()), true);
            case Object array when isDecoded(array) -> decodeArray(code, array);
            default -> buildArray(code, value);
        }
        return code;
    }

    /** The components of {@code record}, read once by reflection. */
    private List<Part> parts(Record record) {
        return recordParts.computeIfAbsent(record, key -> {
            var components = record.getClass().getRecordComponents();
            var values = SupportedValues.components(record);
            return IntStream.range(0, components.length)
                    .mapToObj(index -> new Part(components[index].getType(), values.get(index)))
                    .toList();
        });
    }

    /** {@code new T[length]}, then its elements that are not {@code null} or {@code false}. */
    private CodeBuilder buildArray(CodeBuilder code, Object array) {
        var component = array.getClass().getComponentType();
        code.loadConstant(Array.getLength(array));
        if (component.isPrimitive()) {
            code.newarray(TypeKind.from(describe(component)));
        } else {
            code.anewarray(describe(component));
        }
        return fill(code, describe(array.getClass()), stores(array));
    }

    /** A primitive array other than {@code boolean[]}, decoded from string constants. */
    private static boolean isDecoded(Object value) {
        var component = value.getClass().getComponentType();
        return component != null && component.isPrimitive() && component != boolean.class;
    }

    /** The stores filling the array a collection, a map or an array that is not decoded is built from. */
    private List<Store> stores(Object value) {
        return switch (value) {
            case List<?> list -> elementStores(list);
            case Set<?> set -> elementStores(SupportedValues.canonicalOrder(set));
            case Map<?, ?> map -> entryStores(map);
            default -> arrayStores(value);
        };
    }

    private List<Store> elementStores(List<?> elements) {
        var stores = new ArrayList<Store>();
        for (var element : elements) {
            stores.add(store(stores.size(), new Part(Object.class, element)));
        }
        return stores;
    }

    private List<Store> entryStores(Map<?, ?> map) {
        var stores = new ArrayList<Store>();
        for (var key : SupportedValues.canonicalOrder(map.keySet())) {
            var keyPart = new Part(Object.class, key);
            var valuePart = new Part(Object.class, map.get(key));
            stores.add(new Store(stores.size(), code -> {
                part(code, keyPart);
                part(code, valuePart);
                code.invokestatic(MAP, "entry", MethodTypeDesc.of(ENTRY, ConstantDescs.CD_Object, ConstantDescs.CD_Object), true);
            }, STORE + partSize(keyPart) + partSize(valuePart) + INSTRUCTION));
        }
        return stores;
    }

    /** Only the elements that are not {@code null} or {@code false}: a new array holds those already. */
    private List<Store> arrayStores(Object array) {
        var component = array.getClass().getComponentType();
        var stores = new ArrayList<Store>();
        for (var index = 0; index < Array.getLength(array); index++) {
            var element = Array.get(array, index);
            if (element != null && !Boolean.FALSE.equals(element)) {
                stores.add(store(index, new Part(component, element)));
            }
        }
        return stores;
    }

    private Store store(int index, Part part) {
        return new Store(index, code -> part(code, part), STORE + partSize(part));
    }

    /**
     * Fills the array on the stack, leaving it there: in place when the stores fit, otherwise
     * through methods taking the array, each holding as many stores as fit.
     */
    private CodeBuilder fill(CodeBuilder code, ClassDesc arrayType, List<Store> stores) {
        var kind = TypeKind.from(arrayType.componentType());
        var groups = groups(stores);
        if (groups.size() <= 1) {
            stores.forEach(store -> store.emit(code, CodeBuilder::dup, kind));
            return code;
        }
        var type = MethodTypeDesc.of(ConstantDescs.CD_void, arrayType);
        for (var group : groups) {
            var name = helper(type, filler -> {
                group.forEach(store -> store.emit(filler, arrayCode -> arrayCode.aload(0), kind));
                filler.return_();
            });
            code.dup().invokestatic(host, name, type);
        }
        return code;
    }

    /** {@code stores} in order, cut into groups whose code fits {@link #FILL_LIMIT}. */
    private static List<List<Store>> groups(List<Store> stores) {
        var groups = new ArrayList<List<Store>>();
        var group = new ArrayList<Store>();
        var size = 0;
        for (var store : stores) {
            if (!group.isEmpty() && size + store.size() > FILL_LIMIT) {
                groups.add(group);
                group = new ArrayList<>();
                size = 0;
            }
            group.add(store);
            size += store.size();
        }
        if (!group.isEmpty()) {
            groups.add(group);
        }
        return groups;
    }

    /** Pushes a part: a primitive as a constant, a small part built in place, a large one by a method of its own. */
    private void part(CodeBuilder code, Part part) {
        if (part.type().isPrimitive()) {
            code.loadConstant(primitive(part.value()));
        } else if (size(part.value()) <= PART_LIMIT) {
            build(code, part.value());
        } else {
            var returned = MethodTypeDesc.of(describe(part.type()));
            code.invokestatic(host, methodBuilding(returned, part.value()), returned);
        }
    }

    /** The code {@link #part} emits, at most. */
    private int partSize(Part part) {
        if (part.type().isPrimitive()) {
            return INSTRUCTION;
        }
        var size = size(part.value());
        if (size > PART_LIMIT) {
            return INSTRUCTION;
        }
        return size;
    }

    /**
     * The code {@link #build} emits for {@code value}, at most. Filling through methods takes less
     * code than filling in place, which this counts.
     */
    private int size(Object value) {
        if (isScalar(value)) {
            return 2 * INSTRUCTION;
        }
        var known = sizes.get(value);
        if (known != null) {
            return known;
        }
        var size = 3 * INSTRUCTION + switch (value) {
            case Record record -> parts(record).stream().mapToInt(this::partSize).sum();
            case Object array when isDecoded(array) ->
                    DECODE + PrimitiveArrays.maxChunks(Array.getLength(array)) * (STORE + INSTRUCTION);
            default -> stores(value).stream().mapToInt(Store::size).sum();
        };
        sizes.put(value, size);
        return size;
    }

    /**
     * {@code new T[length]} filled from the big-endian bytes of {@code array}, held by string
     * constants of one char per byte, joined:
     * {@code ByteBuffer.wrap(String.join("", chunks).getBytes(ISO_8859_1)).asTBuffer().get(result)}.
     */
    private CodeBuilder decodeArray(CodeBuilder code, Object array) {
        var component = array.getClass().getComponentType();
        var chunks = PrimitiveArrays.latin1Chunks(PrimitiveArrays.bytes(array));
        if (chunks.size() == 1) {
            code.ldc(chunks.getFirst());
        } else {
            var stores = new ArrayList<Store>();
            for (var chunk : chunks) {
                stores.add(new Store(stores.size(), chunkCode -> chunkCode.ldc(chunk), STORE + INSTRUCTION));
            }
            fill(code.ldc("").loadConstant(chunks.size()).anewarray(CHAR_SEQUENCE), CHAR_SEQUENCE.arrayType(), stores)
                    .invokestatic(ConstantDescs.CD_String, "join",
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
                .loadConstant(Array.getLength(array))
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
