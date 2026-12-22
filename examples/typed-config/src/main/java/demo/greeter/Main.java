package demo.greeter;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.Executors;

/** Serves {@code /hello?name=...} with the JDK's HTTP server, on the port of the settings. */
public final class Main {

    private Main() {
    }

    public static void main(String[] args) throws IOException {
        var server = Beans.get(Settings.class).server();
        var greeter = Beans.get(Greeter.class);
        var http = HttpServer.create(new InetSocketAddress(server.port()), server.backlog());
        http.createContext("/hello", exchange -> respond(exchange, greeter.greet(name(exchange.getRequestURI()))));
        http.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        http.start();
        System.out.println("listening on http://localhost:" + server.port() + "/hello?name=you");
    }

    private static String name(URI uri) {
        var query = uri.getRawQuery();
        if (query != null && query.startsWith("name=")) {
            return URLDecoder.decode(query.substring("name=".length()), StandardCharsets.UTF_8);
        }
        return "world";
    }

    private static void respond(HttpExchange exchange, String text) throws IOException {
        var body = (text + "\n").getBytes(StandardCharsets.UTF_8);
        exchange.sendResponseHeaders(200, body.length);
        try (var out = exchange.getResponseBody()) {
            out.write(body);
        }
    }
}
