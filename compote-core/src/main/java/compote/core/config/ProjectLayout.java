package compote.core.config;

import compote.core.internal.FileTrees;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.SortedMap;

/**
 * Where things are in a project. The layout is Maven's, so that Compote and Maven can build the
 * same sources; the output goes to {@code build/} so that the two never clean each other's files.
 */
public record ProjectLayout(Path root) {

    /**
     * Directories that never hold a module of the project: outputs, sources, tool caches, and
     * example projects, which are built on their own.
     */
    private static final Set<String> NOT_MODULES = Set.of("build", "target", "node_modules", "src", "examples");
    /** How deep below the root modules are searched for: {@code app/}, {@code libs/core/}, and so on. */
    private static final int MAX_DEPTH = 4;

    public ProjectLayout {
        root = root.toAbsolutePath().normalize();
    }

    public Path mainJava() {
        return root.resolve("src/main/java");
    }

    public Path mainResources() {
        return root.resolve("src/main/resources");
    }

    public Path moduleInfo() {
        return mainJava().resolve("module-info.java");
    }

    public Path buildDir() {
        return root.resolve("build");
    }

    public Path mainClasses() {
        return buildDir().resolve("classes");
    }

    /**
     * The API of the classes extensions generate, as Java sources: an IDE adds them to the
     * module's sources, since it resolves code against sources and libraries only.
     */
    public Path generatedSources() {
        return buildDir().resolve("generated-sources");
    }

    public Path testJava() {
        return root.resolve("src/test/java");
    }

    public Path testResources() {
        return root.resolve("src/test/resources");
    }

    /** The tests' output, which patches the module's classes when the tests run. */
    public Path testClasses() {
        return buildDir().resolve("test-classes");
    }

    /**
     * The modules of the project rooted here: this directory when it is a module, otherwise the
     * modules found below it, sorted by path. The search skips hidden directories and
     * {@link #NOT_MODULES}, stops at a module and at {@link #MAX_DEPTH}, so that running in the
     * wrong directory never walks a whole disk.
     */
    public List<ProjectLayout> modules() {
        if (Files.isRegularFile(moduleInfo())) {
            return List.of(this);
        }
        var modules = new ArrayList<ProjectLayout>();
        try {
            Files.walkFileTree(root, Set.of(), MAX_DEPTH, new SimpleFileVisitor<>() {
                @Override
                public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attributes) {
                    if (dir.equals(root)) {
                        return FileVisitResult.CONTINUE;
                    }
                    var name = dir.getFileName().toString();
                    if (name.startsWith(".") || NOT_MODULES.contains(name)) {
                        return FileVisitResult.SKIP_SUBTREE;
                    }
                    var module = new ProjectLayout(dir);
                    if (Files.isRegularFile(module.moduleInfo())) {
                        modules.add(module);
                        return FileVisitResult.SKIP_SUBTREE;
                    }
                    return FileVisitResult.CONTINUE;
                }
            });
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return modules.stream().sorted(Comparator.comparing(ProjectLayout::root)).toList();
    }

    /** The files of {@link #mainResources()}, by their path below it with {@code /} separators, sorted. */
    public SortedMap<String, Path> mainResourceFiles() {
        return FileTrees.files(mainResources());
    }

    /** The files of {@link #testResources()}, by their path below it with {@code /} separators, sorted. */
    public SortedMap<String, Path> testResourceFiles() {
        return FileTrees.files(testResources());
    }

    /** The Java sources of the main source set, sorted so that every build sees the same order. */
    public List<Path> mainSources() {
        return javaSources(mainJava());
    }

    /** The Java sources of the tests, sorted; none when there is no {@code src/test/java}. */
    public List<Path> testSources() {
        return javaSources(testJava());
    }

    private static List<Path> javaSources(Path directory) {
        return FileTrees.files(directory).values().stream()
                .filter(file -> file.getFileName().toString().endsWith(".java"))
                .toList();
    }
}
