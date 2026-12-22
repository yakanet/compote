package demo.rest;

import compote.api.Comptime;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * The books, parsed from {@code books.csv} while the module is built. Each method below runs in
 * the build; the class file holds their results, and the CSV is never read at runtime.
 */
final class Catalog {

    private Catalog() {
    }

    @Comptime
    static List<Book> books() {
        try (var csv = Catalog.class.getModule().getResourceAsStream("demo/rest/books.csv")) {
            return new String(csv.readAllBytes(), StandardCharsets.UTF_8).lines().skip(1).map(Catalog::book).toList();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** The books by id, as written in a URL. */
    @Comptime
    static Map<String, Book> byId() {
        return books().stream().collect(Collectors.toMap(book -> String.valueOf(book.id()), Function.identity()));
    }

    /** The whole catalog as JSON: the server sends this string as is. */
    @Comptime
    static String json() {
        return books().stream().map(Book::toJson).collect(Collectors.joining(",", "[", "]"));
    }

    private static Book book(String line) {
        var fields = line.split(",", 4);
        return new Book(Integer.parseInt(fields[0]), fields[1], fields[2], Integer.parseInt(fields[3]));
    }
}
