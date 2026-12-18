package io.github.str4ng3r.connection;

import io.github.str4ng3r.JormException;
import io.github.str4ng3r.common.Delete;
import io.github.str4ng3r.common.Selector;
import io.github.str4ng3r.common.Update;
import io.github.str4ng3r.sql.CursorPage;
import io.github.str4ng3r.sql.EntitySelector;
import io.github.str4ng3r.sql.OffsetPage;
import io.github.str4ng3r.sql.RowMapper;

import java.sql.ResultSet;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * The operations of {@code Runner}, with the type chosen per call instead of per instance, and
 * unchecked errors: every method throws {@link JormException} instead of {@code SQLException}.
 * {@link Jorm} implements it with a connection from the pool for each call, and the {@code tx} of
 * {@link Jorm#transaction} with the connection of the transaction.
 *
 * <p>The methods that take a {@code Class} and a filter build the {@code SELECT} from the entity
 * ({@link EntitySelector}), with the dialect of the database:
 * {@code select(UserDao.class, s -> s.where("role = :role", "role", "admin"))}.
 */
public interface Queries {

    // ---- select -------------------------------------------------------------

    <T> List<T> select(Selector selector, Class<T> type);

    /** Manual mapping; the mapper may throw {@code SQLException}. */
    <T> List<T> select(Selector selector, RowMapper<T> mapper);

    default <T> List<T> select(Selector selector, Function<ResultSet, T> mapper) {
        return select(selector, RowMapper.of(mapper));
    }

    /** Every row of the entity's table. */
    <T> List<T> select(Class<T> type);

    /** The entity's table and columns, with the filter you add (it may be null). */
    <T> List<T> select(Class<T> type, Consumer<Selector> filter);

    // ---- one row ------------------------------------------------------------

    /** The only row of the query, or empty; throws when there is more than one. */
    <T> Optional<T> selectOne(Selector selector, Class<T> type);

    <T> Optional<T> selectOne(Selector selector, RowMapper<T> mapper);

    <T> Optional<T> selectOne(Class<T> type, Consumer<Selector> filter);

    /** The row whose {@code @Id} is {@code id}, or empty. */
    <T> Optional<T> findById(Class<T> type, Object id);

    // ---- pages --------------------------------------------------------------

    <T> OffsetPage<T> selectPaginated(int currentPage, int pageSize, Selector selector, Class<T> type);

    <T> OffsetPage<T> selectPaginated(int currentPage, int pageSize, Selector selector, RowMapper<T> mapper);

    default <T> OffsetPage<T> selectPaginated(int currentPage, int pageSize, Selector selector,
                                              Function<ResultSet, T> mapper) {
        return selectPaginated(currentPage, pageSize, selector, RowMapper.of(mapper));
    }

    <T> OffsetPage<T> selectPaginated(int currentPage, int pageSize, Class<T> type, Consumer<Selector> filter);

    /**
     * One page of a cursor (keyset) query. On {@link Jorm} the connection goes back to the pool when
     * this returns, so {@code withCount()} on the page takes another one.
     */
    <T> CursorPage<T> selectCursor(int pageSize, String cursor, Selector selector, Class<T> type);

    <T> CursorPage<T> selectCursor(int pageSize, String cursor, Selector selector, RowMapper<T> mapper);

    default <T> CursorPage<T> selectCursor(int pageSize, String cursor, Selector selector,
                                           Function<ResultSet, T> mapper) {
        return selectCursor(pageSize, cursor, selector, RowMapper.of(mapper));
    }

    /** The filter must add the {@code orderBy}, ending in a unique column. */
    <T> CursorPage<T> selectCursor(int pageSize, String cursor, Class<T> type, Consumer<Selector> filter);

    // ---- writes -------------------------------------------------------------

    /** Insert, or update when the {@code @Id} is set and the row exists (same as {@code Runner.insert}). */
    <T> int insert(Class<T> type, T entity);

    /** Batch insert, flushing every {@code batchSize} rows. */
    <T> void insert(Class<T> type, List<T> entities, int batchSize);

    int update(Update update);

    /** Soft delete when the table's entity has {@code @DeletedAt}, real {@code DELETE} otherwise. */
    int delete(Delete delete);

    /** Real {@code DELETE}, even when the entity has {@code @DeletedAt}. */
    int hardDelete(Delete delete);

    /** Deletes the entity by its {@code @Id}: soft delete when it has {@code @DeletedAt}. */
    <T> int delete(T entity);

    /** Real {@code DELETE} of the entity by its {@code @Id}. */
    <T> int hardDelete(T entity);

    /** @deprecated use {@link #delete(Delete)} or {@link #hardDelete(Delete)}. */
    @Deprecated
    default int delete(Delete delete, boolean hardDelete) {
        return hardDelete ? hardDelete(delete) : delete(delete);
    }

    /** @deprecated use {@link #delete(Object)} or {@link #hardDelete(Object)}. */
    @Deprecated
    default <T> int delete(T entity, boolean hardDelete) {
        return hardDelete ? hardDelete(entity) : delete(entity);
    }
}
