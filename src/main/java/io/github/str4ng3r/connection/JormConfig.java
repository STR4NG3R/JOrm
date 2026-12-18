package io.github.str4ng3r.connection;

import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Properties;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Settings read from {@code jorm.properties}: the connection, the pool, the read replicas and
 * the migrations all live in the same file.
 *
 * <p>Values can reference environment variables or system properties with {@code ${NAME}}, so
 * secrets do not need to live in the file. The file is {@code jorm.properties} on the classpath,
 * or the path given with {@code -Djorm.config=/path/to/file.properties}.
 */
public final class JormConfig {
    public static final String FILE_PROPERTY = "jorm.config";
    public static final String DEFAULT_FILE = "jorm.properties";

    private static final Pattern VARIABLE = Pattern.compile("\\$\\{([^}]+)}");

    private final Properties props;

    private JormConfig(Properties props) {
        this.props = props;
    }

    /** Copies {@code properties}, so later changes to the original do not affect this configuration. */
    public static JormConfig from(Properties properties) {
        Properties copy = new Properties();
        for (String key : properties.stringPropertyNames()) copy.setProperty(key, properties.getProperty(key));
        return new JormConfig(copy);
    }

    public static JormConfig load() throws IOException {
        String path = System.getProperty(FILE_PROPERTY);
        if (path != null && !path.isEmpty()) return load(Paths.get(path));

        ClassLoader cl = Thread.currentThread().getContextClassLoader();
        if (cl == null) cl = JormConfig.class.getClassLoader();
        try (InputStream in = cl.getResourceAsStream(DEFAULT_FILE)) {
            if (in == null)
                throw new FileNotFoundException(DEFAULT_FILE + " was not found on the classpath "
                        + "(or point to one with -D" + FILE_PROPERTY + "=/path/to/file.properties)");
            Properties p = new Properties();
            p.load(in);
            return new JormConfig(p);
        }
    }

    public static JormConfig load(Path file) throws IOException {
        Properties p = new Properties();
        try (InputStream in = Files.newInputStream(file)) {
            p.load(in);
        }
        return new JormConfig(p);
    }

    /** The value with its {@code ${NAME}} references resolved, or {@code null} if the key is absent. */
    public String get(String key) {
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

    public String get(String key, String defaultValue) {
        String v = get(key);
        return v == null || v.isEmpty() ? defaultValue : v;
    }

    public int getInt(String key, int defaultValue) {
        String v = get(key);
        if (v == null || v.isEmpty()) return defaultValue;
        try {
            return Integer.parseInt(v.trim());
        } catch (NumberFormatException e) {
            throw new IllegalStateException(key + " must be a number, got '" + v + "'");
        }
    }

    public long getLong(String key, long defaultValue) {
        String v = get(key);
        if (v == null || v.isEmpty()) return defaultValue;
        try {
            return Long.parseLong(v.trim());
        } catch (NumberFormatException e) {
            throw new IllegalStateException(key + " must be a number, got '" + v + "'");
        }
    }

    public boolean getBoolean(String key, boolean defaultValue) {
        String v = get(key);
        return v == null || v.isEmpty() ? defaultValue : Boolean.parseBoolean(v.trim());
    }
}
