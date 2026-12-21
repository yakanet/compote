package compote.core.resolve;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;

/**
 * Computes each key's value once, even when several threads ask at the same time; a failure is
 * remembered like a value. The computation may itself ask for other keys.
 */
final class Memo<K, V> {

    private final ConcurrentHashMap<K, CompletableFuture<V>> values = new ConcurrentHashMap<>();

    V get(K key, Function<K, V> compute) {
        CompletableFuture<V> created = new CompletableFuture<>();
        CompletableFuture<V> existing = values.putIfAbsent(key, created);
        if (existing != null) {
            return Parallel.join(existing);
        }
        try {
            V value = compute.apply(key);
            created.complete(value);
            return value;
        } catch (RuntimeException | Error e) {
            created.completeExceptionally(e);
            throw e;
        }
    }
}
