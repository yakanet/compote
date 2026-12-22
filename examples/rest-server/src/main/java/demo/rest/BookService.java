package demo.rest;

import compote.indexed.Indexed;
import io.helidon.common.media.type.MediaTypes;
import io.helidon.http.Status;
import io.helidon.webserver.http.HttpRules;
import io.helidon.webserver.http.HttpService;
import io.helidon.webserver.http.ServerRequest;
import io.helidon.webserver.http.ServerResponse;
import jakarta.inject.Inject;
import jakarta.inject.Singleton;

/** {@code GET /books} and {@code GET /books/{id}}, answered from values computed at build time. */
@Indexed
@Singleton
public class BookService implements HttpService {

    private final Catalog catalog;
    private final Statistics statistics;

    @Inject
    public BookService(Catalog catalog, Statistics statistics) {
        this.catalog = catalog;
        this.statistics = statistics;
    }

    @Override
    public void routing(HttpRules rules) {
        rules.get("/books", (request, response) -> {
                    statistics.served();
                    sendJson(response, catalog.json());
                })
                .get("/books/{id}", this::one);
    }

    private void one(ServerRequest request, ServerResponse response) {
        statistics.served();
        var id = request.path().pathParameters().get("id");
        var book = catalog.byId().get(id);
        if (book == null) {
            response.status(Status.NOT_FOUND_404).send("no book " + id);
            return;
        }
        sendJson(response, book.toJson());
    }

    private static void sendJson(ServerResponse response, String json) {
        response.headers().contentType(MediaTypes.APPLICATION_JSON);
        response.send(json);
    }
}
