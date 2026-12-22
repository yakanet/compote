package demo.rest;

import io.helidon.webserver.WebServer;
import io.helidon.webserver.http.HttpRouting;
import io.helidon.webserver.http.HttpService;

/** {@code compote run -- [port]}: serves every {@code @Indexed} service, on port 8080 by default. */
public class Server {

    public static void main(String[] args) {
        var server = WebServer.builder()
                .port(port(args))
                .routing(Server::services)
                .build()
                .start();
        System.out.println("listening on http://localhost:" + server.port());
    }

    /** The services of the index Compote generated while compiling: no classpath scanning at startup. */
    private static void services(HttpRouting.Builder routing) {
        for (var type : IndexedClasses.classes()) {
            try {
                routing.register((HttpService) type.getConstructor().newInstance());
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException("cannot create " + type, e);
            }
        }
    }

    private static int port(String[] args) {
        if (args.length == 0) {
            return 8080;
        }
        return Integer.parseInt(args[0]);
    }
}
