package io.github.str4ng3r.connection;

import io.github.str4ng3r.sql.Runner;

import java.sql.Connection;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * The {@code tx} of {@link Jorm#transaction}: the same methods as {@link Jorm}, all on the one
 * connection of the transaction. Do not keep it after the lambda returns.
 */
public final class Transaction extends QueriesBase {
    private final Connection connection;
    private final Set<String> writtenTables = Collections.synchronizedSet(new LinkedHashSet<String>());

    Transaction(Connection connection) {
        this.connection = connection;
    }

    /**
     * The connection of the transaction, for raw JDBC. Do not close it or commit on it.
     * Statements run directly on it are not tracked by the cache; call {@link Jorm#invalidateCache}.
     */
    public Connection connection() {
        return connection;
    }

    @Override
    <T, R> R onRead(Call<T, R> call) throws Exception {
        return call.run(runner());
    }

    @Override
    <T, R> R onWrite(Call<T, R> call) throws Exception {
        return call.run(runner());
    }

    private <T> Runner<T> runner() {
        return new Runner<T>(connection).onWrite(writtenTables::add);
    }

    Set<String> writtenTables() {
        synchronized (writtenTables) {
            return new LinkedHashSet<>(writtenTables);
        }
    }
}
