package io.github.str4ng3r.migration;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Runs and reverts {@link Migration}s, recording them in the {@code migrations} table
 * (created on first use).
 *
 * <p>Each migration runs in its own transaction together with its bookkeeping row. PostgreSQL
 * rolls DDL back; MySQL and Oracle commit DDL implicitly, so a failing migration there can
 * leave partial changes: keep one logical change per migration.
 *
 * <p>Like {@code Runner}, it uses the given connection and never closes it. It is not
 * thread-safe, and two instances migrating the same database at once are not coordinated:
 * run migrations from a single process at startup.
 */
public class MigrationRunner {
    public static final String TABLE = "migrations";

    private final Connection connection;
    private final Dialect dialect;

    public MigrationRunner(Connection connection) throws SQLException {
        this.connection = connection;
        this.dialect = Dialect.of(connection);
    }

    /** Names of the migrations already applied, oldest first. */
    public List<String> applied() throws SQLException {
        ensureTable();
        List<String> names = new ArrayList<>();
        try (Statement st = connection.createStatement();
             ResultSet rs = st.executeQuery("SELECT name FROM " + TABLE + " ORDER BY version, name")) {
            while (rs.next()) names.add(rs.getString(1));
        }
        return names;
    }

    /** Names of the given migrations that have not been applied yet, in execution order. */
    public List<String> pending(List<? extends Migration> migrations) throws SQLException {
        Set<String> done = new HashSet<>(applied());
        return sorted(migrations).stream().map(Migration::name)
                .filter(n -> !done.contains(n)).collect(Collectors.toList());
    }

    public List<String> run(Migration... migrations) throws SQLException {
        return run(Arrays.asList(migrations));
    }

    /**
     * Applies every pending migration in timestamp order.
     *
     * @return the names of the migrations executed by this call
     * @throws SQLException if one fails; it is rolled back and the following ones do not run,
     *                      while the ones that already succeeded stay applied
     */
    public List<String> run(List<? extends Migration> migrations) throws SQLException {
        List<Migration> ordered = sorted(migrations);
        Set<String> done = new HashSet<>(applied());
        List<String> executed = new ArrayList<>();
        for (Migration m : ordered) {
            if (done.contains(m.name())) continue;
            inTransaction(m, () -> {
                m.up(new MigrationContext(connection));
                try (PreparedStatement ps = connection.prepareStatement(
                        "INSERT INTO " + TABLE + " (version, name) VALUES (?, ?)")) {
                    ps.setLong(1, m.timestamp());
                    ps.setString(2, m.name());
                    ps.executeUpdate();
                }
            });
            executed.add(m.name());
        }
        return executed;
    }

    /**
     * Reverts the most recently applied migration.
     *
     * @return the name reverted, or {@code null} if nothing was applied
     * @throws SQLException if that migration is not among {@code migrations} or its {@code down} fails
     */
    public String revert(List<? extends Migration> migrations) throws SQLException {
        List<String> done = applied();
        if (done.isEmpty()) return null;
        String last = done.get(done.size() - 1);
        Migration m = null;
        for (Migration candidate : migrations) if (candidate.name().equals(last)) m = candidate;
        if (m == null) throw new SQLException("Cannot revert '" + last + "': no migration with that name was provided");
        final Migration target = m;
        inTransaction(target, () -> {
            target.down(new MigrationContext(connection));
            try (PreparedStatement ps = connection.prepareStatement("DELETE FROM " + TABLE + " WHERE name = ?")) {
                ps.setString(1, target.name());
                ps.executeUpdate();
            }
        });
        return last;
    }

    public String revert(Migration... migrations) throws SQLException {
        return revert(Arrays.asList(migrations));
    }

    // -------------------------------------------------------------------------

    private interface Step {
        void run() throws Exception;
    }

    private void inTransaction(Migration m, Step step) throws SQLException {
        boolean autoCommit = connection.getAutoCommit();
        connection.setAutoCommit(false);
        try {
            step.run();
            connection.commit();
        } catch (Exception e) {
            try {
                connection.rollback();
            } catch (SQLException rollbackError) {
                e.addSuppressed(rollbackError);
            }
            throw new SQLException("Migration " + m.name() + " failed: " + e.getMessage(), e);
        } finally {
            connection.setAutoCommit(autoCommit);
        }
    }

    private List<Migration> sorted(List<? extends Migration> migrations) {
        Set<String> names = new LinkedHashSet<>();
        List<Migration> list = new ArrayList<>(migrations);
        for (Migration m : list) {
            m.timestamp(); // validates the name
            if (!names.add(m.name())) throw new IllegalArgumentException("Duplicate migration name: " + m.name());
        }
        list.sort((a, b) -> {
            int c = Long.compare(a.timestamp(), b.timestamp());
            return c != 0 ? c : a.name().compareTo(b.name());
        });
        return list;
    }

    private void ensureTable() throws SQLException {
        if (!dialect.columns(connection, null, TABLE).isEmpty()) return;
        try (Statement st = connection.createStatement()) {
            st.execute(dialect.createMigrationsTable(TABLE));
        }
        if (!connection.getAutoCommit()) connection.commit();
    }
}
