package common;

import io.github.str4ng3r.common.Selector;
import io.github.str4ng3r.common.SqlParameter;
import io.github.str4ng3r.exceptions.InvalidSqlGenerationException;

import java.util.Arrays;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Small in-memory cache whose key is built from the query itself: tables, entity type, generated
 * SQL and bound parameters. The same query with other parameters gets another entry.
 */
public class QueryCache {

    private static final class Entry {
        final Object value;
        final long expiresAt;

        Entry(Object value, long expiresAt) {
            this.value = value;
            this.expiresAt = expiresAt;
        }
    }

    private final ConcurrentHashMap<String, Entry> entries = new ConcurrentHashMap<>();
    private final long ttlMs;

    public QueryCache(long ttlMs) {
        this.ttlMs = ttlMs;
    }

    /** {@code tables|entity|sql|parameters}, e.g. {@code users|app.UserDao|SELECT ... WHERE role = ?|[admin]}. */
    public static String key(Class<?> type, Selector selector) throws InvalidSqlGenerationException {
        SqlParameter query = selector.getSqlAndParameters();
        return String.join(",", selector.getTableNames()) + "|" + type.getName()
                + "|" + query.getSql() + "|" + query.getListParameters();
    }

    /** The cached value if it is still fresh, otherwise whatever {@code loader} returns (which is then cached). */
    @SuppressWarnings("unchecked")
    public <V> V get(String key, Callable<V> loader) throws Exception {
        Entry hit = entries.get(key);
        if (hit != null && hit.expiresAt > System.currentTimeMillis()) return (V) hit.value;
        V value = loader.call();
        entries.put(key, new Entry(value, System.currentTimeMillis() + ttlMs));
        return value;
    }

    /** Drops every entry whose query touched {@code table}. Call it after the write has committed. */
    public void invalidate(String table) {
        entries.keySet().removeIf(k -> Arrays.asList(k.substring(0, k.indexOf('|')).split(",")).contains(table));
    }
}
