package io.github.str4ng3r.cache;

import java.util.Collection;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * The cache JOrm uses when you do not plug another one: a bounded in-memory map that evicts the
 * least recently used entry when full and ignores entries past their TTL. Not shared between
 * application instances.
 */
public final class InMemoryCache implements CacheProvider {

    private static final class Entry {
        final Object value;
        final long expiresAtNanos;
        final Set<String> tables;

        Entry(Object value, long expiresAtNanos, Set<String> tables) {
            this.value = value;
            this.expiresAtNanos = expiresAtNanos;
            this.tables = tables;
        }
    }

    private final Map<String, Entry> entries;

    public InMemoryCache(final int maxEntries) {
        if (maxEntries < 1) throw new IllegalArgumentException("maxEntries must be at least 1");
        this.entries = new LinkedHashMap<String, Entry>(16, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<String, Entry> eldest) {
                return size() > maxEntries;
            }
        };
    }

    @Override
    public synchronized Object get(String key) {
        Entry e = entries.get(key);
        if (e == null) return null;
        if (System.nanoTime() - e.expiresAtNanos >= 0) {
            entries.remove(key);
            return null;
        }
        return e.value;
    }

    @Override
    public synchronized void put(String key, Object value, long ttlMs, Collection<String> tables) {
        Set<String> names = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        names.addAll(tables);
        entries.put(key, new Entry(value, System.nanoTime() + ttlMs * 1_000_000L, names));
    }

    @Override
    public synchronized void invalidate(String table) {
        Iterator<Map.Entry<String, Entry>> it = entries.entrySet().iterator();
        while (it.hasNext()) if (it.next().getValue().tables.contains(table)) it.remove();
    }

    @Override
    public synchronized void clear() {
        entries.clear();
    }

    /** Number of entries, expired ones included until they are looked up. */
    public synchronized int size() {
        return entries.size();
    }
}
