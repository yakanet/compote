package compote.core;

import java.nio.file.Path;
import java.util.List;

/**
 * The project as an IDE needs it, found from the {@code module-info.java} files and dependency
 * resolution alone: nothing is compiled, so that a project that does not compile still opens.
 *
 * @param root     the project directory
 * @param modules  the modules, in build order
 * @param problems what resolution reported, such as unknown coordinates; the model holds what
 *                 could be found despite them
 */
public record ProjectModel(Path root, List<Module> modules, List<Problem> problems) {

    public ProjectModel {
        modules = List.copyOf(modules);
        // Each module resolves the dependencies of the project modules it requires: their problems once.
        problems = problems.stream().distinct().toList();
    }

    /**
     * One module. Directories are given whether they exist or not.
     *
     * @param projectModules     the project modules it requires, directly or not, in build order
     * @param testProjectModules the other project modules its tests run with
     * @param buildDir           where Compote writes, which an IDE excludes
     * @param generatedSources   the API of the classes its extensions generate, as Java sources written by each build
     * @param libraries          the modules it is compiled, run or tested against, in module path order,
     *                           then those only its tests use
     */
    public record Module(String name, Path root, Path mainJava, Path mainResources, Path testJava, Path testResources,
                         Path buildDir, Path classes, Path testClasses, Path generatedSources, List<String> projectModules,
                         List<String> testProjectModules, List<Library> libraries) {

        public Module {
            projectModules = List.copyOf(projectModules);
            testProjectModules = List.copyOf(testProjectModules);
            libraries = List.copyOf(libraries);
        }
    }

    /**
     * A module that is not one of the project: a resolved jar, or a module shipped with Compote.
     * An IDE maps the two uses to its own scopes.
     *
     * @param origin Maven coordinates, or Compote's name for a module it ships
     * @param main   what the module's own code uses it for
     * @param test   what the module's tests use it for
     */
    public record Library(String moduleName, Path path, String origin, Use main, Use test) {

        /** This library, used by the tests as {@code use} says. */
        public Library usedByTests(Use use) {
            return new Library(moduleName, path, origin, main, use);
        }
    }

    /**
     * What a library is needed for.
     *
     * @param compile on the module path code is compiled against: false for a library only another one needs
     * @param runtime on the module path code runs with: false for {@code requires static}
     */
    public record Use(boolean compile, boolean runtime) {

        public static final Use NONE = new Use(false, false);
    }
}
