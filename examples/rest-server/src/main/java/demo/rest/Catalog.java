package demo.rest;

import compote.api.Comptime;
import jakarta.inject.Singleton;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * The books, parsed from {@code books.csv} while the module is built, and a bean: {@link #load()}
 * runs in the build, the class file holds its result, and the container injects that value. The
 * CSV is never read at runtime.
 *
 * @param byId the books by id, as written in a URL
 * @param json the whole catalog as JSON: the server sends this string as is
 */
public record Catalog(Map<String, Book> byId, String json) {

    @Comptime
    @Singleton
    public static Catalog load() {
        try (var csv = Catalog.class.getModule().getResourceAsStream("demo/rest/books.csv")) {
            var books = new String(csv.readAllBytes(), StandardCharsets.UTF_8).lines().skip(1).map(Catalog::book).toList();
            return new Catalog(
                    books.stream().collect(Collectors.toMap(book -> String.valueOf(book.id()), Function.identity())),
                    books.stream().map(Book::toJson).collect(Collectors.joining(",", "[", "]")));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static Book book(String line) {
        var fields = line.split(",", 4);
        return new Book(Integer.parseInt(fields[0]), fields[1], fields[2], Integer.parseInt(fields[3]));
    }
}
