package io.github.str4ng3r.sql;

import io.github.str4ng3r.JormException;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.function.Function;

/**
 * Maps the current row of a {@link ResultSet}. Unlike a plain {@code Function}, it may throw
 * {@link SQLException}, so a mapper needs no {@code try/catch}:
 *
 * <pre>
 * public static final RowMapper&lt;UserDao&gt; MAPPER = rs -&gt; new UserDao(rs.getInt("id"), rs.getString("name"));
 * </pre>
 *
 * It is also a {@code Function<ResultSet, T>} (wrapping the {@code SQLException} in a
 * {@link JormException}), so it can be passed anywhere a function was accepted before.
 */
@FunctionalInterface
public interface RowMapper<T> extends Function<ResultSet, T> {

    /** Reads the current row. Do not move the cursor or close the {@code ResultSet}. */
    T map(ResultSet rs) throws SQLException;

    @Override
    default T apply(ResultSet rs) {
        try {
            return map(rs);
        } catch (SQLException e) {
            throw new JormException(e.getMessage(), e);
        }
    }

    /** Adapts a function written before {@code RowMapper} existed. */
    static <T> RowMapper<T> of(Function<ResultSet, T> function) {
        if (function instanceof RowMapper) return (RowMapper<T>) function;
        return function::apply;
    }
}
