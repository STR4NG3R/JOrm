package io.github.str4ng3r.migration;

import java.io.IOException;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.Collections;
import java.util.List;

/** Entry point to call when your application starts. */
public final class Migrations {
    private Migrations() {
    }

    /** Same as {@link #runOnStartup(MigrationConfig, Connection)} with {@link MigrationConfig#load()}. */
    public static List<String> runOnStartup(Connection connection) throws IOException, SQLException {
        return runOnStartup(MigrationConfig.load(), connection);
    }

    /**
     * Runs the pending migrations of {@code jorm.migrations.package} only when
     * {@code jorm.migrations.run-on-startup=true}; otherwise does nothing.
     *
     * @return the names of the migrations executed (empty when disabled or none pending)
     */
    public static List<String> runOnStartup(MigrationConfig config, Connection connection)
            throws IOException, SQLException {
        if (!config.isRunOnStartup()) return Collections.emptyList();
        return new MigrationRunner(connection).run(MigrationLoader.fromPackage(config.getPackage()));
    }
}
