package compote.core.internal;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.Semaphore;
import java.util.function.Function;

/** Runs independent I/O-bound work on virtual threads. */
public final class Parallel {

    private Parallel() {
    }

    /** Applies {@code work} to every item, one virtual thread each; results keep the order of the items. */
    public static <T, R> List<R> map(List<T> items, Function<T, R> work) {
        return map(items, Integer.MAX_VALUE, work);
    }

    /**
     * Like {@link #map(List, Function)}, with at most {@code concurrency} items worked on at once:
     * local files block their carrier thread and each holds file descriptors.
     */
    public static <T, R> List<R> map(List<T> items, int concurrency, Function<T, R> work) {
        var permits = new Semaphore(concurrency);
        var tasks = items.stream().<Callable<R>>map(item -> () -> {
            permits.acquire();
            try {
                return work.apply(item);
            } finally {
                permits.release();
            }
        }).toList();
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var results = new ArrayList<R>();
            for (var future : executor.invokeAll(tasks)) {
                results.add(join(future));
            }
            return results;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrupted", e);
        }
    }

    public static <R> R join(Future<R> future) {
        try {
            return future.get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrupted", e);
        } catch (ExecutionException e) {
            if (e.getCause() instanceof RuntimeException runtime) {
                throw runtime;
            }
            if (e.getCause() instanceof Error error) {
                throw error;
            }
            throw new IllegalStateException(e.getCause());
        }
    }
}
