package io.github.str4ng3r.connection;

import io.github.str4ng3r.common.Delete;
import io.github.str4ng3r.common.Selector;
import io.github.str4ng3r.common.Update;
import io.github.str4ng3r.exceptions.InvalidCurrentPageException;
import io.github.str4ng3r.exceptions.InvalidSqlGenerationException;
import io.github.str4ng3r.sql.CursorPage;
import io.github.str4ng3r.sql.OffsetPage;
import io.github.str4ng3r.sql.Runner;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Function;

/**
 * The {@code tx} of {@link Jorm#transaction}: the same methods as {@link Jorm}, all on the one
 * connection of the transaction. Do not keep it after the lambda returns.
 */
public final class Transaction implements Queries {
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

    private <T> Runner<T> runner() {
        return new Runner<T>(connection).onWrite(writtenTables::add);
    }

    Set<String> writtenTables() {
        synchronized (writtenTables) {
            return new LinkedHashSet<>(writtenTables);
        }
    }

    @Override
    public <T> List<T> select(Selector selector, Class<T> type) throws SQLException, InvalidSqlGenerationException {
        return this.<T>runner().select(selector, type);
    }

    @Override
    public <T> List<T> select(Selector selector, Function<ResultSet, T> mapper)
            throws SQLException, InvalidSqlGenerationException {
        return this.<T>runner().select(selector, mapper);
    }

    @Override
    public <T> OffsetPage<T> selectPaginated(int currentPage, int pageSize, Selector selector, Class<T> type)
            throws SQLException, InvalidSqlGenerationException, InvalidCurrentPageException {
        return this.<T>runner().selectPaginated(currentPage, pageSize, selector, type);
    }

    @Override
    public <T> OffsetPage<T> selectPaginated(int currentPage, int pageSize, Selector selector,
                                             Function<ResultSet, T> mapper)
            throws SQLException, InvalidSqlGenerationException, InvalidCurrentPageException {
        return this.<T>runner().selectPaginated(currentPage, pageSize, selector, mapper);
    }

    @Override
    public <T> CursorPage<T> selectCursor(int pageSize, String cursor, Selector selector, Class<T> type)
            throws SQLException, InvalidSqlGenerationException {
        return this.<T>runner().selectCursor(pageSize, cursor, selector, type);
    }

    @Override
    public <T> CursorPage<T> selectCursor(int pageSize, String cursor, Selector selector,
                                          Function<ResultSet, T> mapper)
            throws SQLException, InvalidSqlGenerationException {
        return this.<T>runner().selectCursor(pageSize, cursor, selector, mapper);
    }

    @Override
    public <T> int insert(Class<T> type, T entity)
            throws SQLException, InvalidSqlGenerationException, IllegalAccessException {
        return this.<T>runner().insert(type, entity);
    }

    @Override
    public <T> void insert(Class<T> type, List<T> entities, int batchSize)
            throws SQLException, InvalidSqlGenerationException, IllegalAccessException {
        this.<T>runner().insert(type, entities, batchSize);
    }

    @Override
    public int update(Update update) throws SQLException, InvalidSqlGenerationException {
        return this.runner().update(update);
    }

    @Override
    public int delete(Delete delete, boolean hardDelete) throws SQLException, InvalidSqlGenerationException {
        return this.runner().delete(delete, hardDelete);
    }

    @Override
    public <T> int delete(T entity, boolean hardDelete) throws SQLException, InvalidSqlGenerationException {
        return this.<T>runner().delete(entity, hardDelete);
    }
}
