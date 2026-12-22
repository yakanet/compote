package compote.inject;

import java.lang.classfile.ClassBuilder;
import java.lang.classfile.ClassFile;
import java.lang.classfile.CodeBuilder;
import java.lang.classfile.attribute.InnerClassInfo;
import java.lang.classfile.attribute.InnerClassesAttribute;
import java.lang.classfile.attribute.NestHostAttribute;
import java.lang.classfile.attribute.NestMembersAttribute;
import java.lang.classfile.attribute.SignatureAttribute;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.DirectMethodHandleDesc;
import java.lang.constant.DynamicCallSiteDesc;
import java.lang.constant.MethodHandleDesc;
import java.lang.constant.MethodTypeDesc;
import java.lang.reflect.AccessFlag;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Optional;
import java.util.SequencedMap;
import java.util.SortedMap;

/**
 * Writes the container class: for each bean {@code i}, a private static method {@code bean$i}
 * that returns it, and {@code public static <T> T get(Class<T>)} for the types a single
 * unqualified bean is. A dependent bean is created by {@code bean$i} itself, calling its
 * constructor or factory method with the beans it needs. A {@code @Singleton} is created by {@code create$i} into
 * the final field of a nested holder class, so that the JVM's class initialization makes it
 * lazy, single and free of locks once created. A Provider is a lambda over {@code bean$j}: no
 * reflection, no proxy.
 *
 * @param className the container's class
 * @param major     the class file version, that of the module's sources
 */
record ContainerWriter(ClassDesc className, int major) {

    private static final ClassDesc PROVIDER = ClassDesc.of("jakarta.inject.Provider");
    private static final ClassDesc NO_SUCH_ELEMENT = ClassDesc.of("java.util.NoSuchElementException");
    private static final DirectMethodHandleDesc METAFACTORY = ConstantDescs.ofCallsiteBootstrap(
            ClassDesc.of("java.lang.invoke.LambdaMetafactory"), "metafactory", ConstantDescs.CD_CallSite,
            ConstantDescs.CD_MethodType, ConstantDescs.CD_MethodHandle, ConstantDescs.CD_MethodType);
    private static final String GET_SIGNATURE = "<T:Ljava/lang/Object;>(Ljava/lang/Class<TT;>;)TT;";
    private static final String INSTANCE = "instance";

    /**
     * How the container creates a bean.
     *
     * @param singleton whether a single instance is kept
     * @param arguments what each parameter of its creator receives
     * @param creator   its constructor, or the static factory method returning it
     */
    record BeanCode(boolean singleton, List<Argument> arguments, DirectMethodHandleDesc creator) {

        /** The bean class, or the erased return type of its factory. */
        ClassDesc type() {
            return creator.invocationType().returnType();
        }
    }

    /**
     * @param bean     the index of the bean passed
     * @param provider whether a Provider of it is passed instead
     */
    record Argument(int bean, boolean provider) {
    }

    /** The container, then a holder class per singleton, by binary name. */
    SequencedMap<String, byte[]> write(List<BeanCode> beans, SortedMap<String, Integer> lookups) {
        var holders = new ArrayList<ClassDesc>();
        for (int i = 0; i < beans.size(); i++) {
            if (beans.get(i).singleton()) {
                holders.add(holder(i));
            }
        }
        var classes = new LinkedHashMap<String, byte[]>();
        classes.put(binaryName(className), ClassFile.of().build(className, builder -> {
            builder.withVersion(major, 0)
                    .withFlags(ClassFile.ACC_PUBLIC | ClassFile.ACC_FINAL | ClassFile.ACC_SUPER)
                    .withMethodBody(ConstantDescs.INIT_NAME, ConstantDescs.MTD_void, ClassFile.ACC_PRIVATE, code -> code
                            .aload(0)
                            .invokespecial(ConstantDescs.CD_Object, ConstantDescs.INIT_NAME, ConstantDescs.MTD_void)
                            .return_());
            for (int i = 0; i < beans.size(); i++) {
                writeBean(builder, i, beans);
            }
            builder.withMethod("get", MethodTypeDesc.of(ConstantDescs.CD_Object, ConstantDescs.CD_Class),
                    ClassFile.ACC_PUBLIC | ClassFile.ACC_STATIC, method -> method
                            .with(SignatureAttribute.of(method.constantPool().utf8Entry(GET_SIGNATURE)))
                            .withCode(code -> writeGet(code, beans, lookups)));
            if (!holders.isEmpty()) {
                builder.with(NestMembersAttribute.ofSymbols(holders))
                        .with(InnerClassesAttribute.of(holders.stream().map(this::innerClass).toList()));
            }
        }));
        for (int i = 0; i < beans.size(); i++) {
            if (beans.get(i).singleton()) {
                classes.put(binaryName(holder(i)), holderClass(i, beans.get(i).type()));
            }
        }
        return classes;
    }

    private void writeBean(ClassBuilder builder, int index, List<BeanCode> beans) {
        var bean = beans.get(index);
        var type = MethodTypeDesc.of(bean.type());
        if (!bean.singleton()) {
            builder.withMethodBody(beanMethod(index), type, ClassFile.ACC_PRIVATE | ClassFile.ACC_STATIC,
                    code -> construct(code, bean, beans).areturn());
            return;
        }
        builder.withMethodBody(createMethod(index), type, ClassFile.ACC_PRIVATE | ClassFile.ACC_STATIC,
                code -> construct(code, bean, beans).areturn());
        builder.withMethodBody(beanMethod(index), type, ClassFile.ACC_PRIVATE | ClassFile.ACC_STATIC,
                code -> code.getstatic(holder(index), INSTANCE, bean.type()).areturn());
    }

    /** {@code private static final class Beans$Singleton<i>}, whose initializer calls {@code create$i}. */
    private byte[] holderClass(int index, ClassDesc type) {
        var holder = holder(index);
        return ClassFile.of().build(holder, builder -> builder
                .withVersion(major, 0)
                .withFlags(ClassFile.ACC_FINAL | ClassFile.ACC_SUPER)
                .withField(INSTANCE, type, ClassFile.ACC_PRIVATE | ClassFile.ACC_STATIC | ClassFile.ACC_FINAL)
                .withMethodBody(ConstantDescs.CLASS_INIT_NAME, ConstantDescs.MTD_void, ClassFile.ACC_STATIC, code -> code
                        .invokestatic(className, createMethod(index), MethodTypeDesc.of(type))
                        .putstatic(holder, INSTANCE, type)
                        .return_())
                .with(NestHostAttribute.of(className))
                .with(InnerClassesAttribute.of(innerClass(holder))));
    }

    /** Leaves a new instance of {@code bean} on the stack. */
    private CodeBuilder construct(CodeBuilder code, BeanCode bean, List<BeanCode> beans) {
        var creator = bean.creator();
        var isConstructor = creator.kind() == DirectMethodHandleDesc.Kind.CONSTRUCTOR;
        if (isConstructor) {
            code.new_(bean.type()).dup();
        }
        var parameters = creator.invocationType().parameterList();
        for (int i = 0; i < parameters.size(); i++) {
            var argument = bean.arguments().get(i);
            var passed = beans.get(argument.bean()).type();
            var supplier = MethodTypeDesc.of(passed);
            if (argument.provider()) {
                var target = MethodHandleDesc.ofMethod(DirectMethodHandleDesc.Kind.STATIC, className,
                        beanMethod(argument.bean()), supplier);
                code.invokedynamic(DynamicCallSiteDesc.of(METAFACTORY, "get", MethodTypeDesc.of(PROVIDER),
                        MethodTypeDesc.of(ConstantDescs.CD_Object), target, supplier));
            } else {
                code.invokestatic(className, beanMethod(argument.bean()), supplier);
                if (!passed.equals(parameters.get(i))) {
                    code.checkcast(parameters.get(i));
                }
            }
        }
        if (isConstructor) {
            return code.invokespecial(creator.owner(), ConstantDescs.INIT_NAME,
                    MethodTypeDesc.ofDescriptor(creator.lookupDescriptor()));
        }
        return code.invokestatic(creator.owner(), creator.methodName(), creator.invocationType(), creator.isOwnerInterface());
    }

    private void writeGet(CodeBuilder code, List<BeanCode> beans, SortedMap<String, Integer> lookups) {
        lookups.forEach((type, bean) -> {
            var next = code.newLabel();
            code.aload(0).ldc(ClassDesc.of(type)).if_acmpne(next)
                    .invokestatic(className, beanMethod(bean), MethodTypeDesc.of(beans.get(bean).type()))
                    .areturn();
            code.labelBinding(next);
        });
        code.new_(NO_SUCH_ELEMENT).dup()
                .ldc("no single unqualified bean of type ")
                .aload(0)
                .invokevirtual(ConstantDescs.CD_Class, "getName", MethodTypeDesc.of(ConstantDescs.CD_String))
                .invokevirtual(ConstantDescs.CD_String, "concat",
                        MethodTypeDesc.of(ConstantDescs.CD_String, ConstantDescs.CD_String))
                .invokespecial(NO_SUCH_ELEMENT, ConstantDescs.INIT_NAME,
                        MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String))
                .athrow();
    }

    private InnerClassInfo innerClass(ClassDesc holder) {
        var simpleName = holder.displayName().substring(className.displayName().length() + 1);
        return InnerClassInfo.of(holder, Optional.of(className), Optional.of(simpleName),
                AccessFlag.PRIVATE, AccessFlag.STATIC, AccessFlag.FINAL);
    }

    private ClassDesc holder(int index) {
        return className.nested("Singleton" + index);
    }

    private static String binaryName(ClassDesc type) {
        return type.packageName() + "." + type.displayName();
    }

    private static String beanMethod(int index) {
        return "bean$" + index;
    }

    private static String createMethod(int index) {
        return "create$" + index;
    }
}
