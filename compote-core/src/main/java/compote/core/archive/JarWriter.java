package compote.core.archive;

import compote.core.internal.FileTrees;
import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeSet;
import java.util.jar.Attributes;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;

/**
 * Writes a module's jar so that the same classes always give the same bytes: entries sorted by
 * name, every directory listed, one fixed timestamp, and a manifest that names no JDK.
 *
 * @param timestamp the time of every entry
 */
public record JarWriter(Instant timestamp) {

    private static final int BUFFER = 64 * 1024;

    /** The default timestamp: the earliest a zip entry holds in every time zone. */
    public static final Instant DEFAULT_TIMESTAMP = Instant.parse("1980-02-01T00:00:00Z");

    /**
     * The timestamp {@code SOURCE_DATE_EPOCH} gives, in seconds since the epoch, as the
     * reproducible-builds convention says; {@link #DEFAULT_TIMESTAMP} without it.
     *
     * @throws IllegalArgumentException when it is not a number of seconds
     */
    public static Instant timestamp(Map<String, String> environment) {
        var epoch = environment.get("SOURCE_DATE_EPOCH");
        if (epoch == null || epoch.isBlank()) {
            return DEFAULT_TIMESTAMP;
        }
        try {
            return Instant.ofEpochSecond(Long.parseLong(epoch.strip()));
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("SOURCE_DATE_EPOCH must be a number of seconds, found: " + epoch, e);
        }
    }

    /**
     * Writes {@code jar} from the files of {@code classes}, {@code module-info.class} rewritten to
     * declare {@code mainClass} and every package; replaces the jar only once complete.
     *
     * @throws IllegalStateException when {@code classes} holds a manifest: the build writes it
     */
    public void write(Path jar, Path classes, Optional<String> mainClass) {
        var files = FileTrees.files(classes);
        if (files.containsKey(JarFile.MANIFEST_NAME)) {
            throw new IllegalStateException(classes.resolve(JarFile.MANIFEST_NAME) + ": the build writes the jar's manifest");
        }
        try {
            Files.createDirectories(jar.getParent());
            var partial = jar.resolveSibling(jar.getFileName() + ".partial");
            // ZipOutputStream writes headers byte by byte.
            try (var output = new JarOutputStream(new BufferedOutputStream(Files.newOutputStream(partial), BUFFER))) {
                output.putNextEntry(entry("META-INF/"));
                output.closeEntry();
                output.putNextEntry(entry(JarFile.MANIFEST_NAME));
                manifest(mainClass).write(output);
                output.closeEntry();
                for (var directory : directories(files.keySet())) {
                    output.putNextEntry(entry(directory));
                    output.closeEntry();
                }
                var packages = ModuleDescriptorAttributes.packages(classes);
                for (var file : files.entrySet()) {
                    output.putNextEntry(entry(file.getKey()));
                    var bytes = Files.readAllBytes(file.getValue());
                    if (file.getKey().equals("module-info.class")) {
                        bytes = ModuleDescriptorAttributes.with(bytes, mainClass, packages);
                    }
                    output.write(bytes);
                    output.closeEntry();
                }
            }
            Files.move(partial, jar, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * The manifest, written first as {@link java.util.jar.JarInputStream} expects, by hand: given
     * to {@link JarOutputStream}, it would get the current time.
     */
    private static Manifest manifest(Optional<String> mainClass) {
        var manifest = new Manifest();
        var attributes = manifest.getMainAttributes();
        attributes.put(Attributes.Name.MANIFEST_VERSION, "1.0");
        mainClass.ifPresent(name -> attributes.put(Attributes.Name.MAIN_CLASS, name));
        return manifest;
    }

    private JarEntry entry(String name) {
        var entry = new JarEntry(name);
        entry.setTimeLocal(LocalDateTime.ofInstant(timestamp, ZoneOffset.UTC));
        return entry;
    }

    /** The directories holding {@code names}, each ending with a slash, parents first. */
    private static List<String> directories(Iterable<String> names) {
        var directories = new TreeSet<String>();
        for (var name : names) {
            for (var slash = name.indexOf('/'); slash >= 0; slash = name.indexOf('/', slash + 1)) {
                directories.add(name.substring(0, slash + 1));
            }
        }
        directories.remove("META-INF/");
        return List.copyOf(directories);
    }
}
