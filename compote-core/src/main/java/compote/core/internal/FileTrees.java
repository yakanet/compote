package compote.core.internal;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.SortedMap;
import java.util.TreeMap;

/** File tree operations. */
public final class FileTrees {

    private FileTrees() {
    }

    /**
     * The regular files below {@code root}, keyed by their path from it with {@code /} separators,
     * sorted, so that every build sees them in the same order; empty when {@code root} does not exist.
     */
    public static SortedMap<String, Path> files(Path root) {
        var files = new TreeMap<String, Path>();
        if (!Files.isDirectory(root)) {
            return files;
        }
        try (var found = Files.find(root, Integer.MAX_VALUE, (file, attributes) -> attributes.isRegularFile())) {
            found.forEach(file -> files.put(root.relativize(file).toString().replace(file.getFileSystem().getSeparator(), "/"), file));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return files;
    }

    /** Deletes a directory and everything below it; does nothing if it does not exist. */
    public static void deleteRecursively(Path root) {
        if (!Files.exists(root)) {
            return;
        }
        try (var walk = Files.walk(root)) {
            var deepestFirst = walk.sorted(Comparator.reverseOrder()).toList();
            for (var path : deepestFirst) {
                Files.delete(path);
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
