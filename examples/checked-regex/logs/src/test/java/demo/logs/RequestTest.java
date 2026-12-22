package demo.logs;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class RequestTest {

    @Test
    void parsesALineWithoutItsQueryString() {
        assertEquals(Optional.of(new Request("127.0.0.1", "GET", "/books", 200)),
                Request.parse("127.0.0.1 - frank [10/Oct/2000:13:55:36 -0700] \"GET /books?page=2 HTTP/1.1\" 200 2326"));
    }

    @Test
    void skipsWhatIsNotALogLine() {
        assertEquals(Optional.empty(), Request.parse("GET /books"));
    }

    @Test
    void summarizesByStatusClassThenMostRequestedPaths() {
        var summary = Main.summary(List.of(
                "10.0.0.1 - - [22/Dec/2026:10:00:00 +0100] \"GET /a HTTP/1.1\" 200 10",
                "10.0.0.2 - - [22/Dec/2026:10:00:01 +0100] \"GET /a?x=1 HTTP/1.1\" 200 10",
                "10.0.0.3 - - [22/Dec/2026:10:00:02 +0100] \"GET /b HTTP/1.1\" 404 -",
                "noise"));

        assertEquals("3 requests, 1 lines skipped\n2xx 2\n4xx 1\n2 /a\n1 /b\n", summary);
    }
}
