package io.github.str4ng3r.migration;

import io.github.str4ng3r.connection.JormConfig;

import java.io.IOException;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;

/**
 * Migration settings read from {@code jorm.properties}.
 *
 * <pre>
 * jorm.migrations.package=app.migrations
 * jorm.migrations.directory=src/main/java/app/migrations
 * jorm.migrations.run-on-startup=false
 * jorm.entities=app.UserDao,app.OrderDao
 * jorm.datasource.url=jdbc:postgresql://localhost:5432/mydb
 * jorm.datasource.username=user
 * jorm.datasource.password=${DB_PASS}
 * </pre>
 *
 * <p>Values can reference environment variables or system properties with {@code ${NAME}}, so
 * secrets do not need to live in the file. The file is {@code jorm.properties} on the classpath,
 * or the path given with {@code -Djorm.config=/path/to/file.properties}.
 */
public final class MigrationConfig {
    public static final String FILE_PROPERTY = JormConfig.FILE_PROPERTY;
    public static final String DEFAULT_FILE = JormConfig.DEFAULT_FILE;

    private final JormConfig config;

    private MigrationConfig(JormConfig config) {
        this.config = config;
    }

    public static MigrationConfig from(Properties properties) {
        return new MigrationConfig(JormConfig.from(properties));
    }

    public static MigrationConfig from(JormConfig config) {
        return new MigrationConfig(config);
    }

    public static MigrationConfig load() throws IOException {
        return new MigrationConfig(JormConfig.load());
    }

    public static MigrationConfig load(Path file) throws IOException {
        return new MigrationConfig(JormConfig.load(file));
    }

    /** Package scanned for {@link Migration} classes. Required. */
    public String getPackage() {
        String value = config.get("jorm.migrations.package");
        if (value == null || value.isEmpty())
            throw new IllegalStateException("jorm.migrations.package is required");
        return value;
    }

    /** Source directory where {@code create} and {@code generate} write. Defaults to {@code src/main/java/<package>}. */
    public Path getDirectory() {
        String value = config.get("jorm.migrations.directory");
        if (value != null && !value.isEmpty()) return Paths.get(value);
        return Paths.get("src/main/java", getPackage().split("\\."));
    }

    /** Whether {@link Migrations#runOnStartup} really runs the pending migrations. Defaults to false. */
    public boolean isRunOnStartup() {
        return config.getBoolean("jorm.migrations.run-on-startup", false);
    }

    /** Entities compared with the database by {@code generate}. */
    public List<Class<?>> getEntities() {
        List<Class<?>> out = new ArrayList<>();
        String value = config.get("jorm.entities");
        if (value == null || value.trim().isEmpty()) return out;
        for (String name : value.split(",")) {
            if (name.trim().isEmpty()) continue;
            try {
                out.add(Class.forName(name.trim(), false, Thread.currentThread().getContextClassLoader()));
            } catch (ClassNotFoundException e) {
                throw new IllegalStateException("jorm.entities: class not found: " + name.trim(), e);
            }
        }
        return out;
    }

    /** Opens a new connection from the {@code jorm.datasource.*} settings; the caller closes it. */
    public Connection connect() throws SQLException {
        String url = config.get("jorm.datasource.url");
        if (url == null || url.isEmpty()) throw new IllegalStateException("jorm.datasource.url is required");
        String user = config.get("jorm.datasource.username");
        if (user == null || user.isEmpty()) return DriverManager.getConnection(url);
        return DriverManager.getConnection(url, user, config.get("jorm.datasource.password"));
    }
}
