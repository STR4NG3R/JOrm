package io.github.str4ng3r.connection;

import io.github.str4ng3r.common.Delete;
import io.github.str4ng3r.common.Selector;
import io.github.str4ng3r.common.Update;
import io.github.str4ng3r.exceptions.InvalidCurrentPageException;
import io.github.str4ng3r.exceptions.InvalidSqlGenerationException;
import io.github.str4ng3r.sql.CursorPage;
import io.github.str4ng3r.sql.OffsetPage;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.function.Function;

/**
 * The operations of {@code Runner}, with the type chosen per call instead of per instance.
 * {@link Jorm} implements it with a connection from the pool for each call, and the {@code tx} of
 * {@link Jorm#transaction} with the connection of the transaction.
 */
public interface Queries {

    <T> List<T> select(Selector selector, Class<T> type) throws SQLException, InvalidSqlGenerationException;

    <T> List<T> select(Selector selector, Function<ResultSet, T> mapper)
            throws SQLException, InvalidSqlGenerationException;

    <T> OffsetPage<T> selectPaginated(int currentPage, int pageSize, Selector selector, Class<T> type)
            throws SQLException, InvalidSqlGenerationException, InvalidCurrentPageException;

    <T> OffsetPage<T> selectPaginated(int currentPage, int pageSize, Selector selector, Function<ResultSet, T> mapper)
            throws SQLException, InvalidSqlGenerationException, InvalidCurrentPageException;

    /**
     * One page of a cursor (keyset) query. On {@link Jorm} the connection goes back to the pool when
     * this returns, so {@code withCount()} on the page takes another one.
     */
    <T> CursorPage<T> selectCursor(int pageSize, String cursor, Selector selector, Class<T> type)
            throws SQLException, InvalidSqlGenerationException;

    <T> CursorPage<T> selectCursor(int pageSize, String cursor, Selector selector, Function<ResultSet, T> mapper)
            throws SQLException, InvalidSqlGenerationException;

    /** Insert, or update when the {@code @Id} is set and the row exists (same as {@code Runner.insert}). */
    <T> int insert(Class<T> type, T entity) throws SQLException, InvalidSqlGenerationException, IllegalAccessException;

    /** Batch insert, flushing every {@code batchSize} rows. */
    <T> void insert(Class<T> type, List<T> entities, int batchSize)
            throws SQLException, InvalidSqlGenerationException, IllegalAccessException;

    int update(Update update) throws SQLException, InvalidSqlGenerationException;

    int delete(Delete delete, boolean hardDelete) throws SQLException, InvalidSqlGenerationException;

    /** Deletes the entity by its {@code @Id}: soft delete when it has {@code @DeletedAt} and {@code hardDelete} is false. */
    <T> int delete(T entity, boolean hardDelete) throws SQLException, InvalidSqlGenerationException;
}
