package compote.indexed;

import com.sun.source.util.JavacTask;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.lang.classfile.ClassFile;
import java.lang.classfile.attribute.SignatureAttribute;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.lang.reflect.ClassFileFormatVersion;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import javax.annotation.processing.AbstractProcessor;
import javax.annotation.processing.ProcessingEnvironment;
import javax.annotation.processing.RoundEnvironment;
import javax.lang.model.SourceVersion;
import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.ModuleElement;
import javax.lang.model.element.NestingKind;
import javax.lang.model.element.TypeElement;
import javax.lang.model.util.ElementFilter;
import javax.tools.Diagnostic;

/**
 * Generates {@code <module name>.IndexedClasses} as bytecode, in the first round, so that the
 * module's own sources can use it. Also installs {@link IndexedValidator}, which checks the
 * indexed classes once they are analyzed.
 */
public final class IndexedProcessor extends AbstractProcessor {

    private static final String INDEX_CLASS = "IndexedClasses";

    private static final ClassDesc LIST = ClassDesc.of("java.util.List");
    private static final String CLASSES_SIGNATURE = "()Ljava/util/List<Ljava/lang/Class<*>;>;";

    private boolean generated;

    @Override
    public synchronized void init(ProcessingEnvironment environment) {
        super.init(environment);
        JavacTask.instance(environment).addTaskListener(new IndexedValidator(environment));
    }

    @Override
    public Set<String> getSupportedAnnotationTypes() {
        return Set.of("*");
    }

    @Override
    public SourceVersion getSupportedSourceVersion() {
        return SourceVersion.latestSupported();
    }

    @Override
    public boolean process(Set<? extends TypeElement> annotations, RoundEnvironment round) {
        TypeElement annotation = processingEnv.getElementUtils().getTypeElement(Indexed.class.getCanonicalName());
        if (round.processingOver() || annotation == null) {
            return false;
        }
        List<TypeElement> indexed = ElementFilter.typesIn(round.getElementsAnnotatedWith(annotation)).stream()
                .sorted(Comparator.comparing(this::binaryName))
                .toList();
        if (generated) {
            for (TypeElement type : indexed) {
                error(type, "@Indexed class generated after the index was written is not indexed");
            }
            return false;
        }
        generated = true;
        ModuleElement module = moduleOf(round);
        if (module == null || module.isUnnamed()) {
            return false;
        }
        boolean accessible = true;
        for (TypeElement type : indexed) {
            if (!isAccessible(type)) {
                error(type, "@Indexed classes must be public, and nested ones static members of public classes");
                accessible = false;
            }
        }
        if (accessible) {
            writeIndex(module, indexed);
        }
        return false;
    }

    private ModuleElement moduleOf(RoundEnvironment round) {
        for (Element root : round.getRootElements()) {
            ModuleElement module = processingEnv.getElementUtils().getModuleOf(root);
            if (module != null) {
                return module;
            }
        }
        return null;
    }

    private static boolean isAccessible(TypeElement type) {
        Element current = type;
        while (current instanceof TypeElement nested) {
            if (!nested.getModifiers().contains(Modifier.PUBLIC)) {
                return false;
            }
            if (nested.getNestingKind() == NestingKind.MEMBER && !nested.getModifiers().contains(Modifier.STATIC)
                    && nested.getKind() == ElementKind.CLASS) {
                return false;
            }
            current = nested.getEnclosingElement();
        }
        return true;
    }

    private void writeIndex(ModuleElement module, List<TypeElement> indexed) {
        String moduleName = module.getQualifiedName().toString();
        String className = moduleName + "." + INDEX_CLASS;
        byte[] bytes = indexClass(className, indexed);
        List<String> errors = ClassFile.of().verify(bytes).stream().map(VerifyError::getMessage).toList();
        if (!errors.isEmpty()) {
            processingEnv.getMessager().printMessage(Diagnostic.Kind.ERROR,
                    "generated " + className + " does not verify: " + errors);
            return;
        }
        try (OutputStream out = processingEnv.getFiler()
                .createClassFile(moduleName + "/" + className, indexed.toArray(Element[]::new))
                .openOutputStream()) {
            out.write(bytes);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * {@code public final class IndexedClasses} with a private constructor and
     * {@code public static List<Class<?>> classes()} returning {@code List.of(A.class, B.class, ...)}.
     */
    private byte[] indexClass(String className, List<TypeElement> indexed) {
        int major = ClassFileFormatVersion.valueOf(processingEnv.getSourceVersion().runtimeVersion()).major();
        return ClassFile.of().build(ClassDesc.of(className), builder -> builder
                .withVersion(major, 0)
                .withFlags(ClassFile.ACC_PUBLIC | ClassFile.ACC_FINAL | ClassFile.ACC_SUPER)
                .withMethodBody(ConstantDescs.INIT_NAME, ConstantDescs.MTD_void, ClassFile.ACC_PRIVATE, code -> code
                        .aload(0)
                        .invokespecial(ConstantDescs.CD_Object, ConstantDescs.INIT_NAME, ConstantDescs.MTD_void)
                        .return_())
                .withMethod("classes", MethodTypeDesc.of(LIST), ClassFile.ACC_PUBLIC | ClassFile.ACC_STATIC, method -> method
                        .with(SignatureAttribute.of(method.constantPool().utf8Entry(CLASSES_SIGNATURE)))
                        .withCode(code -> {
                            code.loadConstant(indexed.size()).anewarray(ConstantDescs.CD_Object);
                            for (int i = 0; i < indexed.size(); i++) {
                                code.dup().loadConstant(i).ldc(ClassDesc.of(binaryName(indexed.get(i)))).aastore();
                            }
                            code.invokestatic(LIST, "of", MethodTypeDesc.of(LIST, ConstantDescs.CD_Object.arrayType()), true)
                                    .areturn();
                        })));
    }

    private String binaryName(TypeElement type) {
        return processingEnv.getElementUtils().getBinaryName(type).toString();
    }

    private void error(Element element, String message) {
        processingEnv.getMessager().printMessage(Diagnostic.Kind.ERROR, message, element);
    }
}
