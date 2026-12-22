package demo.rest;

import jakarta.inject.Singleton;
import java.util.concurrent.atomic.AtomicLong;

/** Counts the book requests served: one instance, shared by the services it is injected into. */
@Singleton
public class Statistics {

    private final AtomicLong served = new AtomicLong();

    void served() {
        served.incrementAndGet();
    }

    long count() {
        return served.get();
    }
}
