package io.github.str4ng3r.migration;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;

/** What a {@link Migration} receives: the connection plus a helper to run SQL. */
public class MigrationContext {
    private final Connection connection;

    MigrationContext(Connection connection) {
        this.connection = connection;
    }

    /** Runs one SQL statement (no trailing semicolon). Parameters are bound, never concatenated. */
    public int execute(String sql, Object... params) throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            for (int i = 0; i < params.length; i++) ps.setObject(i + 1, params[i]);
            return ps.executeUpdate();
        }
    }

    /** The connection of the migration, for anything {@link #execute} does not cover. */
    public Connection getConnection() {
        return connection;
    }
}
