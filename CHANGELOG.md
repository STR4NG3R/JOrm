# Changelog

All notable changes to JOrm are documented here. The section of each version is also used as the
notes of its GitHub Release.

## [1.7.0] - 2026-12-18

### Changed (breaking)

- **Soft-deleted rows are excluded by default**, as the README always said: `Runner` starts with
  `withDeleted(false)` (it was `true`). `select`, `selectOne`, `findById` and the paginated selects
  of `Runner` and `Jorm` no longer return rows marked by `@DeletedAt`. Use
  `new Runner<>(connection).withDeleted(true)` to include them.

### Fixed

- `insert` of an entity whose `@Id` belongs to a soft-deleted row updates that row instead of
  inserting a second one.
- `Runner.transaction(isolation, ...)` and `beginTransaction(isolation)` restore the previous
  isolation level on commit and rollback. Before, the connection kept the transaction's level for
  everything after it (with `SERIALIZABLE` on Oracle it kept reading an old snapshot).

## [1.6.0] - 2026-12-18

Less code for the same queries. `Runner` keeps working as before; the changes that are not
backwards compatible are only in `Jorm` (released in 1.4.0 and 1.5.0).

### Added

- **Selects built from the entity.** `select(UserDao.class)`, `select(UserDao.class, s -> s.where(...))`,
  `selectPaginated(page, size, UserDao.class, filter)` and `selectCursor(size, cursor, UserDao.class, filter)`
  take the table and the columns from the annotations, so the `Selector` only carries the filter.
  `EntitySelector.of(UserDao.class)` returns that `Selector`. The dialect for pagination is read
  from the connection.
- **One row.** `selectOne(...)` returns an `Optional` and fails when the query returns more than
  one row; `findById(UserDao.class, id)` looks the row up by its `@Id`.
- **`RowMapper<T>`**: a mapper that may throw `SQLException`, so it needs no `try/catch`. It is a
  `Function<ResultSet, T>`, and every method that took a `Function` still does.
- **`delete(...)` / `hardDelete(...)`** for a `Delete` builder or an entity, instead of
  `delete(x, true/false)`.
- `where(criteria, name, value)` and `where(criteria)` for a criteria with one parameter or none,
  from querybuilder4j 1.4.0 (also `andWhere`, `having`, `andHaving`).
- `Jorm.cachedSelect(UserDao.class, filter)`.
- `JormException`, with `getSQLException()` to reach the database error.

### Changed (breaking, `Jorm` only)

- `Jorm`, `jorm.primary()` and the `tx` of `transaction` throw the unchecked `JormException`
  instead of `SQLException`, `InvalidSqlGenerationException`, `InvalidCurrentPageException` and
  `IllegalAccessException`. `Jorm.fromProperties()`, `connection()`, `readConnection()` and
  `clearCache()` too. Code that caught `SQLException` around `Jorm` should catch `JormException`.
- In `transaction` / `inTransaction`, an unchecked exception thrown by the lambda reaches the caller
  unchanged after the rollback (it was wrapped in an `SQLException` before); a checked one is
  wrapped in a `JormException`.
- querybuilder4j updated to 1.4.0.

### Deprecated

- `delete(Delete, boolean)` and `delete(entity, boolean)`: use `delete(...)` or `hardDelete(...)`.

## [1.5.0] - 2026-12-18

### Changed (breaking)

- `Jorm` now has the same methods as `Runner`: `select`, `selectPaginated`, `selectCursor`,
  `insert`, `update` and `delete`. Each call takes a free connection from the pool and gives it
  back; selects go to a replica and writes to the primary.
  - Removed `Jorm.read(db -> ...)`, `Jorm.write(db -> ...)` and `Session` (`db.runner()`).
    Replace `jorm.read(db -> db.<UserDao>runner().select(s, UserDao.class))` with
    `jorm.select(s, UserDao.class)`, and `jorm.write(...)` with `jorm.insert/update/delete(...)`.
  - `transaction` and `inTransaction` receive a `Transaction` (`tx`) with the same methods:
    `tx.insert(UserDao.class, user)` instead of `db.<UserDao>runner().insert(UserDao.class, user)`.
    `tx.connection()` is still there for raw JDBC.

### Added

- `jorm.primary()`: the same methods with the selects on the primary node, for a read that must
  see a write you just made.
- `Runner.countWith(source)`, so `CursorPage.withCount()` takes its own connection when the one of
  the page is already back in the pool. `Jorm` uses it.


## [1.4.0] - 2026-12-18

### Added

- **Migrations.** Versioned schema changes as classes with `up()` and `down()`, recorded in a
  `migrations` table. `MigrationRunner` runs and reverts them (one transaction per migration),
  `MigrationGenerator` writes an empty migration (`create`) or one built from the difference
  between your `@Entity` classes and the database (`generate`). PostgreSQL, MySQL and Oracle.
- **Migration settings and command line.** `jorm.properties` sets the migrations package,
  the output directory, the entities and whether migrations run on startup
  (`jorm.migrations.run-on-startup`, `false` by default). `MigrationCli` and
  `scripts/jorm-migrate.sh` offer `create`, `generate`, `run`, `revert` and `show`.
  `MigrationLoader.fromPackage` finds the migrations in a directory or a jar.
- **Connection management.** `Jorm.fromProperties()` opens, pools and closes connections for you
  (`read`, `write`, `transaction`, `inTransaction`; replaced in 1.5.0). The pool is part of the jar, bounded, validates
  idle connections and resets them when they come back. Configured with `jorm.datasource.*`.
- **Read replicas.** `jorm.datasource.replicas` lists read-only nodes: reads go to them in turn,
  writes and transactions to the primary. A replica that fails is skipped for a while, and reads
  fall back to the primary when none is available.
- **Query cache.** `Jorm.cachedSelect` caches a query with a key built from its tables, entity, SQL
  and bound parameters. Writes made through `Jorm` invalidate the cached queries of the tables they
  touched, after the commit. The internal in-memory cache (LRU with TTL) is used by default;
  `Jorm.setCache(cache -> ...)` plugs in Caffeine (`CaffeineCacheProvider`), Redis
  (`RedisCacheProvider`, through Jedis) or your own functions. A cache that fails never fails the query.
- `Runner.onWrite(listener)` reports the tables written through a `Runner`, and
  `Runner.ISOLATION.value()` exposes the JDBC isolation constant.
- GitHub Actions workflow that tests, builds the jar, sources and javadoc, and publishes the release
  when the version in `pom.xml` has no tag yet.
- README: table of contents and examples of a multi-step transaction, a table refactor migration
  and cache usage.

### Changed

- The jar grows from about 74 KB to about 139 KB with the features above. Caffeine and Jedis are
  optional dependencies: add the one you use to your project.

## [1.3.0] - 2026-11-12

### Added

- Cursor (keyset) pagination with `selectCursor`, constant cost per page and no `COUNT`.

### Fixed

- Race condition in the metrics.
- Less overhead when mapping results.

### Documentation

- Using JOrm in a Spring `@Service`, with plain JDBC and in AWS Lambda.

## [1.2.0] - 2026-09-18

### Added

- Test suite shared by PostgreSQL, MySQL and Oracle with Testcontainers, one container per dialect.

### Changed

- Soft delete uses the per-table filtering of querybuilder4j.
- querybuilder4j updated to 1.2.3.

### Fixed

- JDBC resources are closed and the connection state is preserved.
- The entity registry is thread-safe.

## [1.1.1] - 2026-09-18

### Changed

- Reflection metadata is cached to speed up `ResultSet` mapping.

### Documentation

- `Update.excludeColumns`.

## [1.1.0] - 2026-09-18

### Added

- Transactions on `Runner`: callback style and manual, with isolation levels.
- Public `update()`.
- Global metrics with a configurable slow-query threshold, and debug logs.
- Entity scanner with `@CreatedAt` and `@UpdatedAt` hooks.

### Changed

- Moved to querybuilder4j 1.1.1 and redesigned soft delete.
- The package is now `io.github.str4ng3r` (it was `org.example`).

### Fixed

- Mapping an entity no longer modifies the shared registry entry.
- The `createdAt` placeholder is included in batch inserts.

## [1.0] - 2025-02-04

- First release.

[1.7.0]: https://github.com/STR4NG3R/JOrm/releases/tag/1.7.0
[1.6.0]: https://github.com/STR4NG3R/JOrm/releases/tag/1.6.0
[1.5.0]: https://github.com/STR4NG3R/JOrm/releases/tag/1.5.0
[1.4.0]: https://github.com/STR4NG3R/JOrm/releases/tag/1.4.0
[1.3.0]: https://github.com/STR4NG3R/JOrm/releases/tag/1.3.0
[1.2.0]: https://github.com/STR4NG3R/JOrm/releases/tag/1.2.0
[1.1.1]: https://github.com/STR4NG3R/JOrm/releases/tag/1.1.1
[1.1.0]: https://github.com/STR4NG3R/JOrm/releases/tag/1.1.0
[1.0]: https://github.com/STR4NG3R/JOrm/releases/tag/1.0
