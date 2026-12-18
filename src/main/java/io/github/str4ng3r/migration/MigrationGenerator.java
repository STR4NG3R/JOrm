package io.github.str4ng3r.migration;

import io.github.str4ng3r.*;

import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * Creates migration source files: {@link #create} writes an empty one and
 * {@link #generate} writes one from the entities.
 *
 * <p>{@link #generate} compares the {@code @Entity} classes with the live database and writes a
 * migration with the difference: tables that do not exist are created and columns that do not
 * exist are added. It never drops or alters anything, so removed fields, renamed fields and type
 * changes need a hand-written migration (see {@link #create}). Always review the generated file.
 */
public final class MigrationGenerator {
    private MigrationGenerator() {
    }

    /** Computes the difference between the entities and the database without writing anything. */
    public static SchemaDiff diff(Connection connection, Class<?>... entities) throws SQLException {
        Dialect dialect = Dialect.of(connection);
        SchemaDiff diff = new SchemaDiff();
        for (Class<?> entity : entities) {
            Entity meta = entity.getAnnotation(Entity.class);
            if (meta == null) throw new IllegalArgumentException(entity.getName() + " is not annotated with @Entity");
            if (meta.name().isEmpty()) throw new IllegalArgumentException(entity.getName() + ": @Entity needs a name");
            String table = meta.schema().isEmpty() ? meta.name() : meta.schema() + "." + meta.name();

            List<String> ids = new ArrayList<>();
            List<String> names = new ArrayList<>();
            List<String> defs = new ArrayList<>();
            for (Field f : entity.getDeclaredFields()) {
                boolean isId = f.isAnnotationPresent(Id.class);
                Column column = f.getAnnotation(Column.class);
                if (!isId && column == null && !f.isAnnotationPresent(CreatedAt.class)
                        && !f.isAnnotationPresent(UpdatedAt.class) && !f.isAnnotationPresent(DeletedAt.class))
                    continue;
                Class<?> type = column != null && column.type() != Object.class ? column.type() : f.getType();
                String def;
                if (isId) def = dialect.idDefinition(f.getName(), type);
                else {
                    def = f.getName() + " " + dialect.sqlType(type, f.getName());
                    if (f.isAnnotationPresent(CreatedAt.class) || f.isAnnotationPresent(UpdatedAt.class))
                        def += " DEFAULT CURRENT_TIMESTAMP";
                }
                names.add(f.getName());
                defs.add(def);
                if (isId) ids.add(f.getName());
            }
            if (names.isEmpty())
                throw new IllegalArgumentException(entity.getName() + " has no @Id/@Column fields");
            if (ids.size() > 1)
                throw new IllegalArgumentException(entity.getName() + " has more than one @Id");

            Set<String> existing = dialect.columns(connection, meta.schema(), meta.name());
            if (existing.isEmpty()) {
                StringBuilder sb = new StringBuilder("CREATE TABLE ").append(table).append(" (");
                for (int i = 0; i < defs.size(); i++) sb.append(i == 0 ? "\n    " : ",\n    ").append(defs.get(i));
                diff.add(sb.append("\n)").toString(), "DROP TABLE " + table);
            } else {
                for (int i = 0; i < names.size(); i++) {
                    if (existing.contains(names.get(i))) continue;
                    diff.add(dialect.addColumn(table, defs.get(i)),
                            "ALTER TABLE " + table + " DROP COLUMN " + names.get(i));
                }
            }
        }
        return diff;
    }

    /**
     * Writes a migration with the changes found by {@link #diff}.
     *
     * @param name      descriptive name, e.g. {@code "CreateUsers"}; the timestamp is appended
     * @param directory source directory of {@code packageName}, e.g. {@code src/main/java/app/migrations}
     * @return the file written, or {@code null} if the database already matches the entities
     */
    public static Path generate(Connection connection, String name, Path directory, String packageName,
                                Class<?>... entities) throws SQLException, IOException {
        SchemaDiff diff = diff(connection, entities);
        if (diff.isEmpty()) return null;
        return write(name, directory, packageName, diff.getUp(), diff.getDown());
    }

    /** Writes an empty migration to fill in by hand. */
    public static Path create(String name, Path directory, String packageName) throws IOException {
        return write(name, directory, packageName, new ArrayList<String>(), new ArrayList<String>());
    }

    private static Path write(String name, Path directory, String packageName,
                              List<String> up, List<String> down) throws IOException {
        String className = className(name) + System.currentTimeMillis();
        StringBuilder src = new StringBuilder();
        if (packageName != null && !packageName.isEmpty()) src.append("package ").append(packageName).append(";\n\n");
        src.append("import io.github.str4ng3r.migration.Migration;\n")
                .append("import io.github.str4ng3r.migration.MigrationContext;\n\n")
                .append("public class ").append(className).append(" implements Migration {\n\n");
        method(src, "up", up);
        src.append("\n");
        method(src, "down", down);
        src.append("}\n");

        Files.createDirectories(directory);
        Path file = directory.resolve(className + ".java");
        Files.write(file, src.toString().getBytes(StandardCharsets.UTF_8));
        return file;
    }

    private static void method(StringBuilder src, String name, List<String> statements) {
        src.append("    @Override\n    public void ").append(name).append("(MigrationContext ctx) throws Exception {\n");
        for (String sql : statements) src.append("        ctx.execute(\"").append(literal(sql)).append("\");\n");
        src.append("    }\n");
    }

    private static String literal(String sql) {
        return sql.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n");
    }

    private static String className(String name) {
        StringBuilder sb = new StringBuilder();
        for (char c : (name == null ? "" : name).toCharArray())
            if (Character.isJavaIdentifierPart(c)) sb.append(c);
        if (sb.length() == 0) throw new IllegalArgumentException("Migration name must contain letters or digits");
        if (!Character.isJavaIdentifierStart(sb.charAt(0))) sb.insert(0, 'M');
        sb.setCharAt(0, Character.toUpperCase(sb.charAt(0)));
        return sb.toString();
    }
}
