package compote.core.config;

import compote.core.SourceLocation;
import java.util.List;
import java.util.Optional;

/**
 * The configuration of one module, as declared in its {@code module-info.java}.
 *
 * @param name         the module name
 * @param location     where the module is declared
 * @param requires     the {@code requires} directives, in source order
 * @param dependencies the {@code @Dependency} declarations, in source order
 * @param testDependencies the {@code @TestDependency} declarations of Maven coordinates, in source order
 * @param testModules  the {@code @TestDependency} declarations naming a module of the project, in
 *                     source order: the tests run with it and the project modules it requires
 * @param testJdkModules the modules of the JDK that {@code @TestDependency} names, which the tests
 *                     read though the module does not require them
 * @param extensions   the {@code @Extension} declarations of Maven coordinates, in source order
 * @param extensionModules the {@code @Extension} declarations naming a module of the project,
 *                     in source order
 * @param mainClass    the {@code @MainClass} declaration, if any
 */
public record ModuleConfig(
        String name,
        SourceLocation location,
        List<Requirement> requires,
        List<Declaration> dependencies,
        List<Declaration> testDependencies,
        List<ModuleReference> testModules,
        List<String> testJdkModules,
        List<Declaration> extensions,
        List<ModuleReference> extensionModules,
        Optional<MainClassName> mainClass) {

    public ModuleConfig {
        requires = List.copyOf(requires);
        dependencies = List.copyOf(dependencies);
        testDependencies = List.copyOf(testDependencies);
        testModules = List.copyOf(testModules);
        testJdkModules = List.copyOf(testJdkModules);
        extensions = List.copyOf(extensions);
        extensionModules = List.copyOf(extensionModules);
    }

    /** The {@code requires} directive naming {@code moduleName}, if any. */
    public Optional<Requirement> requirement(String moduleName) {
        return requires.stream().filter(requirement -> requirement.moduleName().equals(moduleName)).findFirst();
    }

    /** A {@code requires} directive. */
    public record Requirement(String moduleName, boolean isStatic, boolean isTransitive, SourceLocation location) {
    }

    /** The class declared with {@code @MainClass}, by its binary name, and where. */
    public record MainClassName(String binaryName, SourceLocation location) {
    }

    /** A module of the project named by a declaration, such as {@code @Extension("demo.ext")}, and where. */
    public record ModuleReference(String moduleName, SourceLocation location) {
    }

    /** Maven coordinates declared with {@code @Dependency}, {@code @TestDependency} or {@code @Extension}, already checked. */
    public record Declaration(Coordinates coordinates, SourceLocation location) {
    }
}
