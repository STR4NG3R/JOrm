package io.github.str4ng3r;

import java.sql.SQLException;

/**
 * Unchecked exception thrown by {@code Jorm} and its transactions. The original error (usually an
 * {@link SQLException}) is the cause, so a constraint violation or a timeout can still be told
 * apart with {@link #getSQLException()}.
 */
public class JormException extends RuntimeException {

    public JormException(String message, Throwable cause) {
        super(message, cause);
    }

    /**
     * Returns {@code e} itself when it is already unchecked, otherwise a {@code JormException}
     * whose cause is {@code e}.
     */
    public static RuntimeException wrap(Exception e) {
        if (e instanceof RuntimeException) return (RuntimeException) e;
        return new JormException(e.getMessage(), e);
    }

    /** The {@link SQLException} behind this error, or {@code null} when it did not come from the database. */
    public SQLException getSQLException() {
        for (Throwable t = getCause(); t != null; t = t.getCause())
            if (t instanceof SQLException) return (SQLException) t;
        return null;
    }
}
