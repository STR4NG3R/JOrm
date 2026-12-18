package io.github.str4ng3r.migration;

import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Migration settings read from a properties file.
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
    public static final String FILE_PROPERTY = "jorm.config";
    public static final String DEFAULT_FILE = "jorm.properties";

    private static final Pattern VARIABLE = Pattern.compile("\\$\\{([^}]+)}");

    private final Properties props;

    private MigrationConfig(Properties props) {
        this.props = props;
    }

    public static MigrationConfig from(Properties properties) {
        Properties copy = new Properties();
        for (String key : properties.stringPropertyNames()) copy.setProperty(key, properties.getProperty(key));
        return new MigrationConfig(copy);
    }

    public static MigrationConfig load() throws IOException {
        String path = System.getProperty(FILE_PROPERTY);
        if (path != null && !path.isEmpty()) return load(Paths.get(path));

        ClassLoader cl = Thread.currentThread().getContextClassLoader();
        if (cl == null) cl = MigrationConfig.class.getClassLoader();
        try (InputStream in = cl.getResourceAsStream(DEFAULT_FILE)) {
            if (in == null)
                throw new FileNotFoundException(DEFAULT_FILE + " was not found on the classpath "
                        + "(or point to one with -D" + FILE_PROPERTY + "=/path/to/file.properties)");
            Properties p = new Properties();
            p.load(in);
            return new MigrationConfig(p);
        }
    }

    public static MigrationConfig load(Path file) throws IOException {
        Properties p = new Properties();
        try (InputStream in = Files.newInputStream(file)) {
            p.load(in);
        }
        return new MigrationConfig(p);
    }

    /** Package scanned for {@link Migration} classes. Required. */
    public String getPackage() {
        String value = get("jorm.migrations.package");
        if (value == null || value.isEmpty())
            throw new IllegalStateException("jorm.migrations.package is required");
        return value;
    }

    /** Source directory where {@code create} and {@code generate} write. Defaults to {@code src/main/java/<package>}. */
    public Path getDirectory() {
        String value = get("jorm.migrations.directory");
        if (value != null && !value.isEmpty()) return Paths.get(value);
        return Paths.get("src/main/java", getPackage().split("\\."));
    }

    /** Whether {@link Migrations#runOnStartup} really runs the pending migrations. Defaults to false. */
    public boolean isRunOnStartup() {
        return Boolean.parseBoolean(get("jorm.migrations.run-on-startup"));
    }

    /** Entities compared with the database by {@code generate}. */
    public List<Class<?>> getEntities() {
        List<Class<?>> out = new ArrayList<>();
        String value = get("jorm.entities");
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
        String url = get("jorm.datasource.url");
        if (url == null || url.isEmpty()) throw new IllegalStateException("jorm.datasource.url is required");
        String user = get("jorm.datasource.username");
        if (user == null || user.isEmpty()) return DriverManager.getConnection(url);
        return DriverManager.getConnection(url, user, get("jorm.datasource.password"));
    }

    private String get(String key) {
        String raw = props.getProperty(key);
        if (raw == null) return null;
        Matcher m = VARIABLE.matcher(raw.trim());
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            String name = m.group(1);
            String value = System.getenv(name);
            if (value == null) value = System.getProperty(name);
            if (value == null)
                throw new IllegalStateException(key + " references ${" + name + "}, which is not defined "
                        + "as an environment variable or system property");
            m.appendReplacement(sb, Matcher.quoteReplacement(value));
        }
        m.appendTail(sb);
        return sb.toString();
    }
}
