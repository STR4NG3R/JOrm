package io.github.str4ng3r.cache;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;

import java.time.Duration;
import java.util.Collection;
import java.util.Set;
import java.util.TreeSet;

/**
 * Caffeine as the cache. Caffeine is an optional dependency: add
 * {@code com.github.ben-manes.caffeine:caffeine} (2.9.x for Java 8, 3.x for Java 11+) to your project.
 *
 * <pre>
 * jorm.setCache(cache -&gt; cache.provider(CaffeineCacheProvider.create(Duration.ofMinutes(5), 10_000)));
 * </pre>
 *
 * Expiry and size are decided by the Caffeine cache you pass in; the TTL of JOrm is not applied here.
 */
public final class CaffeineCacheProvider implements CacheProvider {

    private static final class Cached {
        final Object value;
        final Set<String> tables;

        Cached(Object value, Set<String> tables) {
            this.value = value;
            this.tables = tables;
        }
    }

    private final Cache<String, Cached> cache;

    /** Uses a Caffeine cache you built, so you control expiry, size and statistics. */
    @SuppressWarnings("unchecked")
    public CaffeineCacheProvider(Cache<String, ?> cache) {
        this.cache = (Cache<String, Cached>) cache;
    }

    /** A new Caffeine cache that expires entries after {@code ttl} and holds at most {@code maxEntries}. */
    public static CaffeineCacheProvider create(Duration ttl, long maxEntries) {
        return new CaffeineCacheProvider(
                Caffeine.newBuilder().expireAfterWrite(ttl).maximumSize(maxEntries).<String, Cached>build());
    }

    @Override
    public Object get(String key) {
        Cached c = cache.getIfPresent(key);
        return c == null ? null : c.value;
    }

    @Override
    public void put(String key, Object value, long ttlMs, Collection<String> tables) {
        Set<String> names = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        names.addAll(tables);
        cache.put(key, new Cached(value, names));
    }

    @Override
    public void invalidate(String table) {
        cache.asMap().values().removeIf(c -> c.tables.contains(table));
    }

    @Override
    public void clear() {
        cache.invalidateAll();
    }
}
