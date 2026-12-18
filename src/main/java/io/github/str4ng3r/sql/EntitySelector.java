package io.github.str4ng3r.sql;

import io.github.str4ng3r.Entity;
import io.github.str4ng3r.common.Selector;

import java.util.ArrayList;
import java.util.List;

/**
 * Builds the {@link Selector} of an entity from its annotations, so the table and the columns are
 * not written again:
 *
 * <pre>
 * EntitySelector.of(UserDao.class)
 * // SELECT id, name, email, role, password, createdAt, updatedAt, deletedAt FROM users
 * </pre>
 *
 * The result is a plain {@code Selector}: add {@code where}, {@code orderBy}, joins... as usual.
 * Columns are the {@code @Id}, {@code @Column}, {@code @CreatedAt}, {@code @UpdatedAt} and
 * {@code @DeletedAt} fields, in that order.
 */
public final class EntitySelector {
    private EntitySelector() {
    }

    public static Selector of(Class<?> entity) {
        EntityMetaData meta = metadata(entity);
        List<String> columns = new ArrayList<>();
        if (meta.columnId != null) columns.add(meta.columnId);
        columns.addAll(meta.columns);
        if (meta.columnCreatedAt != null) columns.add(meta.columnCreatedAt);
        if (meta.columnUpdatedAt != null) columns.add(meta.columnUpdatedAt);
        if (meta.columnDeletedAt != null) columns.add(meta.columnDeletedAt);
        return new Selector().select(table(meta), columns.toArray(new String[0]));
    }

    /** The {@code @Id} column of the entity. */
    static String idColumn(Class<?> entity) {
        String id = metadata(entity).columnId;
        if (id == null) throw new IllegalArgumentException(entity.getSimpleName() + " has no @Id field");
        return id;
    }

    private static String table(EntityMetaData meta) {
        return ScannerEntity.createKey(meta.tableName, meta.db, meta.schema);
    }

    private static EntityMetaData metadata(Class<?> entity) {
        if (entity == null || !entity.isAnnotationPresent(Entity.class))
            throw new IllegalArgumentException((entity == null ? "null" : entity.getName()) + " is not annotated with @Entity");
        EntityMetaData meta = ScannerEntity.entitiesRegistry.get(entity);
        if (meta == null) {
            ScannerEntity.registryEntity(entity);
            meta = ScannerEntity.entitiesRegistry.get(entity);
        }
        if (meta.tableName == null || meta.tableName.isEmpty())
            throw new IllegalArgumentException(entity.getSimpleName() + ": @Entity needs a name");
        return meta;
    }
}
