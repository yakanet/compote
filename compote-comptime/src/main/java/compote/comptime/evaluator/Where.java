package compote.comptime.evaluator;

import java.lang.classfile.Attributes;
import java.lang.classfile.ClassModel;

/**
 * A place in the module's sources, for problems.
 *
 * @param sourcePath the source file, relative to the source root
 * @param line       the line, or 0 when unknown
 */
record Where(String sourcePath, int line) {

    Where(ClassModel model, int line) {
        this(sourcePath(model), line);
    }

    private static String sourcePath(ClassModel model) {
        var internalName = model.thisClass().asInternalName();
        var directory = internalName.substring(0, internalName.lastIndexOf('/') + 1);
        var file = model.findAttribute(Attributes.sourceFile())
                .map(attribute -> attribute.sourceFile().stringValue())
                .orElse(internalName.substring(directory.length()) + ".java");
        return directory + file;
    }
}
