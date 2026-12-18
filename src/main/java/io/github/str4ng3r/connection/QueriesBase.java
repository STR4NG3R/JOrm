package io.github.str4ng3r.connection;

import io.github.str4ng3r.JormException;
import io.github.str4ng3r.common.Delete;
import io.github.str4ng3r.common.Selector;
import io.github.str4ng3r.common.Update;
import io.github.str4ng3r.sql.CursorPage;
import io.github.str4ng3r.sql.OffsetPage;
import io.github.str4ng3r.sql.RowMapper;
import io.github.str4ng3r.sql.Runner;

import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;

/**
 * Implements {@link Queries} once, on top of a {@link Runner}. Subclasses only decide which
 * connection a read and a write use ({@link Jorm}: the pool; {@link Transaction}: its connection).
 * Checked exceptions become {@link JormException} here.
 */
abstract class QueriesBase implements Queries {

    /** Something to run with a {@code Runner} on the chosen connection. */
    @FunctionalInterface
    interface Call<T, R> {
        R run(Runner<T> runner) throws Exception;
    }

    /** Runs a select. */
    abstract <T, R> R onRead(Call<T, R> call) throws Exception;

    /** Runs an insert, update or delete. */
    abstract <T, R> R onWrite(Call<T, R> call) throws Exception;

    private <T, R> R read(Call<T, R> call) {
        try {
            return onRead(call);
        } catch (Exception e) {
            throw JormException.wrap(e);
        }
    }

    private <T, R> R write(Call<T, R> call) {
        try {
            return onWrite(call);
        } catch (Exception e) {
            throw JormException.wrap(e);
        }
    }

    // ---- select -------------------------------------------------------------

    @Override
    public <T> List<T> select(Selector selector, Class<T> type) {
        return read((Runner<T> r) -> r.select(selector, type));
    }

    @Override
    public <T> List<T> select(Selector selector, RowMapper<T> mapper) {
        return read((Runner<T> r) -> r.select(selector, mapper));
    }

    @Override
    public <T> List<T> select(Class<T> type) {
        return read((Runner<T> r) -> r.select(type));
    }

    @Override
    public <T> List<T> select(Class<T> type, Consumer<Selector> filter) {
        return read((Runner<T> r) -> r.select(type, filter));
    }

    // ---- one row ------------------------------------------------------------

    @Override
    public <T> Optional<T> selectOne(Selector selector, Class<T> type) {
        return read((Runner<T> r) -> r.selectOne(selector, type));
    }

    @Override
    public <T> Optional<T> selectOne(Selector selector, RowMapper<T> mapper) {
        return read((Runner<T> r) -> r.selectOne(selector, mapper));
    }

    @Override
    public <T> Optional<T> selectOne(Class<T> type, Consumer<Selector> filter) {
        return read((Runner<T> r) -> r.selectOne(type, filter));
    }

    @Override
    public <T> Optional<T> findById(Class<T> type, Object id) {
        return read((Runner<T> r) -> r.findById(type, id));
    }

    // ---- pages --------------------------------------------------------------

    @Override
    public <T> OffsetPage<T> selectPaginated(int currentPage, int pageSize, Selector selector, Class<T> type) {
        return read((Runner<T> r) -> r.selectPaginated(currentPage, pageSize, selector, type));
    }

    @Override
    public <T> OffsetPage<T> selectPaginated(int currentPage, int pageSize, Selector selector, RowMapper<T> mapper) {
        return read((Runner<T> r) -> r.selectPaginated(currentPage, pageSize, selector, mapper));
    }

    @Override
    public <T> OffsetPage<T> selectPaginated(int currentPage, int pageSize, Class<T> type, Consumer<Selector> filter) {
        return read((Runner<T> r) -> r.selectPaginated(currentPage, pageSize, type, filter));
    }

    @Override
    public <T> CursorPage<T> selectCursor(int pageSize, String cursor, Selector selector, Class<T> type) {
        return read((Runner<T> r) -> r.selectCursor(pageSize, cursor, selector, type));
    }

    @Override
    public <T> CursorPage<T> selectCursor(int pageSize, String cursor, Selector selector, RowMapper<T> mapper) {
        return read((Runner<T> r) -> r.selectCursor(pageSize, cursor, selector, mapper));
    }

    @Override
    public <T> CursorPage<T> selectCursor(int pageSize, String cursor, Class<T> type, Consumer<Selector> filter) {
        return read((Runner<T> r) -> r.selectCursor(pageSize, cursor, type, filter));
    }

    // ---- writes -------------------------------------------------------------

    @Override
    public <T> int insert(Class<T> type, T entity) {
        return write((Runner<T> r) -> r.insert(type, entity));
    }

    @Override
    public <T> void insert(Class<T> type, List<T> entities, int batchSize) {
        write((Runner<T> r) -> {
            r.insert(type, entities, batchSize);
            return null;
        });
    }

    @Override
    public int update(Update update) {
        return write((Runner<Object> r) -> r.update(update));
    }

    @Override
    public int delete(Delete delete) {
        return write((Runner<Object> r) -> r.delete(delete));
    }

    @Override
    public int hardDelete(Delete delete) {
        return write((Runner<Object> r) -> r.hardDelete(delete));
    }

    @Override
    public <T> int delete(T entity) {
        return write((Runner<T> r) -> r.delete(entity));
    }

    @Override
    public <T> int hardDelete(T entity) {
        return write((Runner<T> r) -> r.hardDelete(entity));
    }
}
