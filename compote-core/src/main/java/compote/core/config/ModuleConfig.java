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
 * @param extensions   the {@code @Extension} declarations, in source order
 */
public record ModuleConfig(
        String name,
        SourceLocation location,
        List<Requirement> requires,
        List<Declaration> dependencies,
        List<Declaration> extensions) {

    public ModuleConfig {
        requires = List.copyOf(requires);
        dependencies = List.copyOf(dependencies);
        extensions = List.copyOf(extensions);
    }

    /** The {@code requires} directive naming {@code moduleName}, if any. */
    public Optional<Requirement> requirement(String moduleName) {
        return requires.stream().filter(requirement -> requirement.moduleName().equals(moduleName)).findFirst();
    }

    /** A {@code requires} directive. */
    public record Requirement(String moduleName, boolean isStatic, boolean isTransitive, SourceLocation location) {
    }

    /** Maven coordinates declared with {@code @Dependency} or {@code @Extension}, already checked. */
    public record Declaration(Coordinates coordinates, SourceLocation location) {
    }
}
