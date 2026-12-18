package io.github.str4ng3r.migration;

/**
 * A reversible schema change.
 *
 * <p>A migration is a class whose name ends with a millisecond timestamp
 * (for example {@code CreateUsers1734486834000}). The timestamp defines the execution order and
 * the full class name is what gets stored in the {@code migrations} table.
 */
public interface Migration {

    /** Applies the change. */
    void up(MigrationContext ctx) throws Exception;

    /** Undoes what {@link #up} did. */
    void down(MigrationContext ctx) throws Exception;

    /** Unique name stored in the {@code migrations} table. Defaults to the simple class name. */
    default String name() {
        return getClass().getSimpleName();
    }

    /**
     * Execution order, taken from the trailing digits of {@link #name()}.
     *
     * @throws IllegalStateException if the name does not end with a timestamp
     */
    default long timestamp() {
        String name = name();
        int start = name.length();
        while (start > 0 && Character.isDigit(name.charAt(start - 1))) start--;
        if (name.length() - start < 13)
            throw new IllegalStateException("Migration name '" + name
                    + "' must end with a 13-digit millisecond timestamp, e.g. CreateUsers1734486834000");
        return Long.parseLong(name.substring(start));
    }
}
