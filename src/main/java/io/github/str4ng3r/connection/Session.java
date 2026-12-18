package io.github.str4ng3r.connection;

import io.github.str4ng3r.sql.Runner;

import java.sql.Connection;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;

/** What {@link Jorm} hands to your code: one leased connection and a way to build {@link Runner}s on it. */
public final class Session {
    private final Connection connection;
    private final Set<String> writtenTables = Collections.synchronizedSet(new LinkedHashSet<String>());

    Session(Connection connection) {
        this.connection = connection;
    }

    /**
     * A {@link Runner} on this session's connection. Create as many as you need, one per entity type.
     * Writes made through it are remembered so {@link Jorm} can invalidate the cached queries of
     * those tables once they are committed.
     */
    public <T> Runner<T> runner() {
        return new Runner<T>(connection).onWrite(writtenTables::add);
    }

    /**
     * The leased connection. Do not close it: {@link Jorm} returns it to the pool. Statements run
     * directly on it are not tracked; call {@link Jorm#invalidateCache} for the tables they change.
     */
    public Connection connection() {
        return connection;
    }

    Set<String> writtenTables() {
        synchronized (writtenTables) {
            return new LinkedHashSet<>(writtenTables);
        }
    }
}
