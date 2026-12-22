package demo.rest;

/** A book of the catalog. */
public record Book(int id, String title, String author, int year) {

    String toJson() {
        return "{\"id\":" + id + ",\"title\":" + quoted(title) + ",\"author\":" + quoted(author) + ",\"year\":" + year + "}";
    }

    private static String quoted(String text) {
        return "\"" + text.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
    }
}
