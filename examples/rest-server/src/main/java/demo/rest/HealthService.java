package demo.rest;

import compote.indexed.Indexed;
import io.helidon.webserver.http.HttpRules;
import io.helidon.webserver.http.HttpService;
import jakarta.inject.Inject;
import jakarta.inject.Singleton;

/** {@code GET /health}, with the number of book requests served. */
@Indexed
@Singleton
public class HealthService implements HttpService {

    private final Statistics statistics;

    @Inject
    public HealthService(Statistics statistics) {
        this.statistics = statistics;
    }

    @Override
    public void routing(HttpRules rules) {
        rules.get("/health", (request, response) -> response.send("ok, " + statistics.count() + " book requests"));
    }
}
