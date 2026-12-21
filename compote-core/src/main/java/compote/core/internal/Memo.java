package compote.core.internal;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;

/**
 * Computes each key's value once, even when several threads ask at the same time; a failure is
 * remembered like a value. The computation may itself ask for other keys.
 */
public final class Memo<K, V> {

    private final ConcurrentHashMap<K, CompletableFuture<V>> values = new ConcurrentHashMap<>();

    public V get(K key, Function<K, V> compute) {
        var created = new CompletableFuture<V>();
        var existing = values.putIfAbsent(key, created);
        if (existing != null) {
            return Parallel.join(existing);
        }
        try {
            var value = compute.apply(key);
            created.complete(value);
            return value;
        } catch (RuntimeException | Error e) {
            created.completeExceptionally(e);
            throw e;
        }
    }
}
