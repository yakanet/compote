package compote.core.archive;

import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassTransform;
import java.lang.classfile.attribute.ModuleMainClassAttribute;
import java.lang.classfile.attribute.ModulePackagesAttribute;
import java.lang.constant.ClassDesc;
import java.lang.constant.PackageDesc;
import java.lang.module.ModuleFinder;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

/**
 * Adds to {@code module-info.class} what the {@code jar} tool adds and javac does not know: the
 * main class, and every package, those holding only resources included, so that the module finds
 * them without scanning the jar.
 */
final class ModuleDescriptorAttributes {

    private ModuleDescriptorAttributes() {
    }

    /** The packages of the module compiled into {@code classes}, as the module system finds them there, sorted. */
    static List<String> packages(Path classes) {
        var modules = ModuleFinder.of(classes).findAll();
        return modules.iterator().next().descriptor().packages().stream().sorted().toList();
    }

    /** {@code moduleInfo} declaring {@code mainClass} and {@code packages}, replacing what it declared. */
    static byte[] with(byte[] moduleInfo, Optional<String> mainClass, List<String> packages) {
        var classFile = ClassFile.of();
        var transform = ClassTransform.dropping(element -> element instanceof ModuleMainClassAttribute
                        || element instanceof ModulePackagesAttribute)
                .andThen(ClassTransform.endHandler(builder -> {
                    mainClass.ifPresent(name -> builder.with(ModuleMainClassAttribute.of(ClassDesc.of(name))));
                    builder.with(ModulePackagesAttribute.ofNames(packages.stream().map(PackageDesc::of).toList()));
                }));
        return classFile.transformClass(classFile.parse(moduleInfo), transform);
    }
}
