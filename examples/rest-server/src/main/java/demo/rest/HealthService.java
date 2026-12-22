package demo.rest;

import compote.indexed.Indexed;
import io.helidon.webserver.http.HttpRules;
import io.helidon.webserver.http.HttpService;

/** {@code GET /health}. */
@Indexed
public class HealthService implements HttpService {

    @Override
    public void routing(HttpRules rules) {
        rules.get("/health", (request, response) -> response.send("ok"));
    }
}
