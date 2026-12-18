package io.github.str4ng3r.cache;

import java.time.Duration;
import java.util.Collection;
import java.util.function.Consumer;

/**
 * What the callback of {@code Jorm.setCache} receives. Pick a provider, or register the three
 * functions that talk to your cache. With neither, JOrm uses its own {@link InMemoryCache}.
 *
 * <pre>
 * jorm.setCache(cache -&gt; cache.ttl(Duration.ofMinutes(5)));                  // internal cache
 * jorm.setCache(cache -&gt; cache.provider(new RedisCacheProvider(jedisPool)));  // Redis
 * jorm.setCache(cache -&gt; cache                                              // your own
 *         .get(key -&gt; map.get(key))
 *         .put((key, value, ttlMs, tables) -&gt; map.put(key, value))
 *         .invalidate(table -&gt; map.clear()));
 * </pre>
 */
public final class CacheSettings {

    @FunctionalInterface
    public interface Getter {
        Object get(String key) throws Exception;
    }

    @FunctionalInterface
    public interface Putter {
        void put(String key, Object value, long ttlMs, Collection<String> tables) throws Exception;
    }

    @FunctionalInterface
    public interface Invalidator {
        void invalidate(String table) throws Exception;
    }

    @FunctionalInterface
    public interface Clearer {
        void clear() throws Exception;
    }

    private CacheProvider provider;
    private Getter getter;
    private Putter putter;
    private Invalidator invalidator;
    private Clearer clearer;
    private Duration ttl = Duration.ofSeconds(60);
    private int maxEntries = 1000;
    private Consumer<Exception> onError = e -> System.err.println("[JORM CACHE] " + e);

    /** How long an entry lives. Default 60 seconds. A single query can override it. */
    public CacheSettings ttl(Duration ttl) {
        if (ttl == null || ttl.isZero() || ttl.isNegative()) throw new IllegalArgumentException("ttl must be positive");
        this.ttl = ttl;
        return this;
    }

    /** Size limit of the internal cache (ignored by other providers). Default 1000. */
    public CacheSettings maxEntries(int maxEntries) {
        this.maxEntries = maxEntries;
        return this;
    }

    /** Use this provider (Redis, Caffeine, your own). */
    public CacheSettings provider(CacheProvider provider) {
        this.provider = provider;
        return this;
    }

    public CacheSettings get(Getter getter) {
        this.getter = getter;
        return this;
    }

    public CacheSettings put(Putter putter) {
        this.putter = putter;
        return this;
    }

    /** Must drop every entry that read {@code table}. */
    public CacheSettings invalidate(Invalidator invalidator) {
        this.invalidator = invalidator;
        return this;
    }

    /** Optional with the function style; needed only for {@code Jorm.clearCache()}. */
    public CacheSettings clear(Clearer clearer) {
        this.clearer = clearer;
        return this;
    }

    /** Called when the cache fails (for example Redis is down). The query still runs on the database. */
    public CacheSettings onError(Consumer<Exception> onError) {
        this.onError = onError == null ? e -> { } : onError;
        return this;
    }

    // -------------------------------------------------------------------------

    long ttlMs() {
        return ttl.toMillis();
    }

    Consumer<Exception> errorHandler() {
        return onError;
    }

    CacheProvider buildProvider() {
        boolean functions = getter != null || putter != null || invalidator != null || clearer != null;
        if (provider != null && functions)
            throw new IllegalStateException("Use either provider(...) or the get/put/invalidate functions, not both");
        if (provider != null) return provider;
        if (!functions) return new InMemoryCache(maxEntries);
        if (getter == null || putter == null || invalidator == null)
            throw new IllegalStateException("A custom cache needs get(...), put(...) and invalidate(...)");

        final Getter g = getter;
        final Putter p = putter;
        final Invalidator i = invalidator;
        final Clearer c = clearer;
        return new CacheProvider() {
            @Override
            public Object get(String key) throws Exception {
                return g.get(key);
            }

            @Override
            public void put(String key, Object value, long ttlMs, Collection<String> tables) throws Exception {
                p.put(key, value, ttlMs, tables);
            }

            @Override
            public void invalidate(String table) throws Exception {
                i.invalidate(table);
            }

            @Override
            public void clear() throws Exception {
                if (c == null)
                    throw new UnsupportedOperationException("clear(...) was not registered in setCache");
                c.clear();
            }
        };
    }
}
