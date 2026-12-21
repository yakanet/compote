package compote.core;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.jar.Attributes;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;

/** A Maven repository on disk, used as a remote repository through a {@code file:} URI. */
public final class TestRepository {

    private final Path root;

    public TestRepository(Path root) {
        this.root = root;
    }

    /** Settings that download from this repository into {@code localRepository}. */
    public ResolverSettings settings(Path localRepository) {
        return new ResolverSettings(localRepository, List.of(root.toUri()));
    }

    /** Publishes a POM declaring {@code coordinates}; {@code body} goes inside {@code <project>}. */
    public TestRepository pom(String coordinates, String body) {
        String[] parts = coordinates.split(":");
        return rawPom(coordinates, """
                <?xml version="1.0" encoding="UTF-8"?>
                <project>
                  <modelVersion>4.0.0</modelVersion>
                  <groupId>%s</groupId>
                  <artifactId>%s</artifactId>
                  <version>%s</version>
                %s</project>
                """.formatted(parts[0], parts[1], parts[2], body));
    }

    /** Publishes {@code content} as the POM of {@code coordinates}. */
    public TestRepository rawPom(String coordinates, String content) {
        put(path(coordinates, "pom"), content.getBytes(StandardCharsets.UTF_8));
        return this;
    }

    /** Publishes an empty jar whose automatic module is named after the coordinates. */
    public TestRepository jar(String coordinates) {
        String[] parts = coordinates.split(":");
        Manifest manifest = new Manifest();
        manifest.getMainAttributes().put(Attributes.Name.MANIFEST_VERSION, "1.0");
        manifest.getMainAttributes().putValue("Automatic-Module-Name", (parts[0] + "." + parts[1]).replace('-', '.'));
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (JarOutputStream jar = new JarOutputStream(bytes, manifest)) {
            jar.flush();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return jar(coordinates, bytes.toByteArray());
    }

    public TestRepository jar(String coordinates, byte[] content) {
        put(path(coordinates, "jar"), content);
        return this;
    }

    /** Publishes a POM without dependencies and a placeholder jar. */
    public TestRepository library(String coordinates, String body) {
        return pom(coordinates, body).jar(coordinates);
    }

    /** Writes a file and its SHA-1 checksum. */
    public void put(String relativePath, byte[] content) {
        write(relativePath, content);
        write(relativePath + ".sha1", sha1(content).getBytes(StandardCharsets.US_ASCII));
    }

    public void write(String relativePath, byte[] content) {
        Path file = root.resolve(relativePath);
        try {
            Files.createDirectories(file.getParent());
            Files.write(file, content);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static String path(String coordinates, String extension) {
        String[] parts = coordinates.split(":");
        return parts[0].replace('.', '/') + "/" + parts[1] + "/" + parts[2] + "/" + parts[1] + "-" + parts[2] + "." + extension;
    }

    private static String sha1(byte[] content) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-1").digest(content));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** The XML of a {@code <dependency>} element. */
    public static String dependency(String coordinates, String extra) {
        String[] parts = coordinates.split(":");
        StringBuilder xml = new StringBuilder("<dependency><groupId>").append(parts[0])
                .append("</groupId><artifactId>").append(parts[1]).append("</artifactId>");
        if (parts.length > 2) {
            xml.append("<version>").append(parts[2]).append("</version>");
        }
        return xml.append(extra).append("</dependency>").toString();
    }

    /** A {@code <dependencies>} section. */
    public static String dependencies(String... dependencies) {
        return "<dependencies>" + String.join("", dependencies) + "</dependencies>\n";
    }
}
