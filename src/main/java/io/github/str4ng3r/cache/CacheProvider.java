package io.github.str4ng3r.cache;

import java.util.Collection;

/**
 * Where cached query results live. JOrm ships an in-memory one ({@link InMemoryCache}) and adapters
 * for Caffeine and Redis; implement this to plug in anything else.
 *
 * <p>Implementations must be thread-safe. Any exception thrown is reported through the
 * {@code onError} callback and the query goes to the database instead, so a cache that is down
 * never breaks a read.
 */
public interface CacheProvider {

    /** The value stored under {@code key}, or {@code null} when absent or expired. */
    Object get(String key) throws Exception;

    /**
     * Stores {@code value} for {@code ttlMs} milliseconds.
     *
     * @param tables the tables the query read; {@link #invalidate} must drop every entry that
     *               lists the given table
     */
    void put(String key, Object value, long ttlMs, Collection<String> tables) throws Exception;

    /** Drops every entry whose query read {@code table}. */
    void invalidate(String table) throws Exception;

    /** Drops everything. */
    void clear() throws Exception;
}
