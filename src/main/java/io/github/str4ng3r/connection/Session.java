package io.github.str4ng3r.connection;

import io.github.str4ng3r.sql.Runner;

import java.sql.Connection;

/** What {@link Jorm} hands to your code: one leased connection and a way to build {@link Runner}s on it. */
public final class Session {
    private final Connection connection;

    Session(Connection connection) {
        this.connection = connection;
    }

    /** A {@link Runner} on this session's connection. Create as many as you need, one per entity type. */
    public <T> Runner<T> runner() {
        return new Runner<>(connection);
    }

    /** The leased connection. Do not close it: {@link Jorm} returns it to the pool. */
    public Connection connection() {
        return connection;
    }
}
