package io.github.str4ng3r.cache;

import io.github.str4ng3r.common.Selector;
import io.github.str4ng3r.common.SqlParameter;
import io.github.str4ng3r.exceptions.InvalidSqlGenerationException;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.function.Consumer;

/**
 * Caches the result of {@code SELECT}s in a {@link CacheProvider}. The key is built from the query
 * itself (tables, entity, SQL and bound parameters), so the same query with other parameters is
 * another entry. A cache that fails never fails the query: the error is reported and the database
 * is used.
 */
public final class QueryCache {

    @FunctionalInterface
    public interface Loader<T> {
        List<T> load() throws SQLException;
    }

    private final CacheProvider provider;
    private final long defaultTtlMs;
    private final Consumer<Exception> onError;

    public QueryCache(CacheProvider provider, long defaultTtlMs, Consumer<Exception> onError) {
        this.provider = provider;
        this.defaultTtlMs = defaultTtlMs;
        this.onError = onError;
    }

    /** Builds the cache described by the callback (see {@link CacheSettings}). */
    public static QueryCache from(Consumer<CacheSettings> config) {
        CacheSettings settings = new CacheSettings();
        config.accept(settings);
        return new QueryCache(settings.buildProvider(), settings.ttlMs(), settings.errorHandler());
    }

    /** {@code tables|entity|sql|parameters}, e.g. {@code users|app.UserDao|SELECT id FROM users WHERE role = ?|[admin]}. */
    public static String key(Class<?> type, Selector selector) throws InvalidSqlGenerationException {
        SqlParameter query = selector.getSqlAndParameters();
        return String.join(",", selector.getTableNames()) + "|" + type.getName()
                + "|" + query.getSql() + "|" + query.getListParameters();
    }

    /**
     * The cached rows for this query, or whatever {@code loader} returns (which is then cached).
     * The list is shared between callers: treat it, and the entities in it, as read-only.
     */
    @SuppressWarnings("unchecked")
    public <T> List<T> select(Selector selector, Class<T> type, long ttlMs, Loader<T> loader) throws SQLException {
        final String key;
        final List<String> tables;
        try {
            key = key(type, selector);
            tables = selector.getTableNames();
        } catch (InvalidSqlGenerationException e) {
            throw new SQLException("Cannot build the query to cache: " + e.getMessage(), e);
        }

        try {
            Object hit = provider.get(key);
            if (hit instanceof List) return (List<T>) hit;
        } catch (Exception e) {
            onError.accept(e);
        }

        List<T> rows = Collections.unmodifiableList(new ArrayList<>(loader.load()));
        try {
            provider.put(key, rows, ttlMs > 0 ? ttlMs : defaultTtlMs, tables);
        } catch (Exception e) {
            onError.accept(e);
        }
        return rows;
    }

    /** Drops the entries that read any of these tables. Never throws. */
    public void invalidate(Collection<String> tables) {
        for (String table : tables) {
            try {
                provider.invalidate(table);
            } catch (Exception e) {
                onError.accept(e);
            }
        }
    }

    /** Drops everything. */
    public void clear() throws Exception {
        provider.clear();
    }
}
