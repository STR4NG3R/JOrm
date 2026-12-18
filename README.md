[![](https://jitpack.io/v/STR4NG3R/JORM.svg)](https://jitpack.io/#STR4NG3R/JORM)

# JOrm

**JOrm** is a lightweight Java ORM focused on simplicity, performance, and minimal footprint.

Designed for environments where heavy ORMs are not ideal:

- ☁️ Serverless platforms (AWS Lambda, Cloud Functions)
- 🔬 Microservices
- ⚡ Lightweight APIs
- 🎯 Applications that require direct SQL control

> **Less than 160KB. Single lightweight dependency, built on JDBC.**

---

## [Features](#table-of-contents)

| Feature | Description |
|---|---|
| 🪶 Lightweight | Less than 160KB jar |
| 🔗 Single dependency | Only the zero-dependency query builder, on top of JDBC |
| 🔨 Query Builder | Fluent API for SELECT, INSERT, UPDATE, DELETE |
| 🗺️ Auto mapping | Automatic entity mapping via annotations |
| ✋ Manual mapping | Full control via `ResultSet` consumer |
| 📄 Pagination | Built-in paginated queries with metadata |
| 🧭 Cursor pagination | Keyset pagination: constant cost per page, no `COUNT`, stable under concurrent writes |
| 🔀 Upsert | Smart insert — updates if record exists |
| 📦 Batch Insert | Efficient bulk inserts with configurable batch size |
| 🗑️ Soft Delete | `@DeletedAt` annotation, transparent filtering |
| 🔗 Joins | INNER, LEFT, RIGHT and CROSS joins in the query builder |
| 📥 WHERE IN | Bind a collection and it expands to one `?` per element |
| 🔁 Transactions | Callback-style or manual commit/rollback with isolation levels |
| 🧬 Migrations | Versioned schema changes: `create` / `generate` / `run` / `revert` |
| 📊 Metrics | Per-query performance tracking with slow query detection |

---

## Table of Contents

- [Features](#features)
- [Installation](#installation)
- [Entity](#entity)
- [SELECT](#select)
- [Pagination](#pagination)
- [Cursor Pagination](#cursor-pagination)
- [Insert / Update (Upsert)](#insert--update-upsert)
- [Batch Insert](#batch-insert)
- [UPDATE](#update)
- [DELETE](#delete)
- [Soft Delete](#soft-delete)
- [Dynamic Query Builder](#dynamic-query-builder)
- [WHERE IN](#where-in)
- [Transactions](#transactions)
- [Migrations](#migrations)
- [Concurrency & Connection Management](#concurrency--connection-management)
- [Relationships (OneToMany / ManyToOne)](#relationships-onetomany--manytoone)
- [Metrics](#metrics)
- [Debug Logging](#debug-logging)
- [Caching](#caching)
- [Why JOrm?](#why-jorm)
- [Testing](#testing)
- [Why JOrm Exists](#why-jorm-exists)
- [License](#license)

---

## [Installation](#table-of-contents)

```xml
<dependency>
    <groupId>io.github.str4ng3r</groupId>
    <artifactId>jorm</artifactId>
    <version>1.0.0</version>
</dependency>
```

---

## [Entity](#table-of-contents)

Annotate your class with `@Entity` and mark fields with the provided annotations:

```java
@Entity(name = "users")
public class UserDao {

    @Id
    Integer id;

    @Column
    String name;

    @Column
    String email;

    @Column
    String role;

    @Column
    String password;

    @CreatedAt
    Timestamp createdAt;

    @UpdatedAt
    Timestamp updatedAt;

    @DeletedAt
    Timestamp deletedAt;
}
```

| Annotation | Behavior |
|---|---|
| `@Id` | Marks the primary key |
| `@Column` | Mapped column, included in INSERT/UPDATE |
| `@CreatedAt` | Auto-set on insert |
| `@UpdatedAt` | Auto-set on update |
| `@DeletedAt` | Used for soft delete |

---

## [SELECT](#table-of-contents)

The entity already knows its table and columns, so a select only needs the filter:

```java
Runner<UserDao> users = new Runner<>(connection);

List<UserDao> all    = users.select(UserDao.class);
List<UserDao> admins = users.select(UserDao.class, s -> s.where("role = :role", "role", "admin"));

Optional<UserDao> one   = users.findById(UserDao.class, 1);
Optional<UserDao> alice = users.selectOne(UserDao.class, s -> s.where("email = :email", "email", "alice@example.com"));
```

`select(UserDao.class, filter)` builds `SELECT id, name, email, role, password, createdAt, updatedAt, deletedAt FROM users` from the annotations (`EntitySelector.of(UserDao.class)` gives that `Selector` if you want it yourself), and the filter adds `where`, `orderBy`, `groupBy`... to it. `selectOne` returns an empty `Optional` when there is no row and fails when there is more than one.

`where("id = :id", "id", 1)` is the short form of `where("id = :id", p -> p.put("id", 1))` for a single parameter, and `where("deletedAt IS NULL")` takes none. Use the lambda when a criteria has several parameters.

For joins, aggregates or only some columns, write the `Selector`:

```java
Selector selector = new Selector()
        .select("users", "id", "name", "email", "role")
        .where("id = :id", "id", 1);

List<UserDao> users = new Runner<UserDao>(connection)
        .select(selector, UserDao.class);
```

### [Manual Mapping](#table-of-contents)

When you need full control over the mapping:

```java
List<UserDao> users = new Runner<UserDao>(connection)
        .select(selector, rs -> new UserDao(
                rs.getInt("id"),
                rs.getString("name"),
                rs.getString("email")
        ));
```

If you use the same mapping logic in multiple places, define it once as a constant on the entity itself to avoid repetition:

```java
@Entity(name = "users")
public class UserDao {

    @Id Integer id;
    @Column String name;
    @Column String email;

    // define the mapper once, reuse everywhere
    public static final RowMapper<UserDao> MAPPER = rs -> new UserDao(
            rs.getInt("id"),
            rs.getString("name").toUpperCase(), // custom conversion
            rs.getString("email"));
}
```

A `RowMapper` may throw `SQLException`, so it needs no `try/catch`. Mappers written as `Function<ResultSet, T>` before it existed still work.

```java
// reuse across different selectors without repeating the lambda
List<UserDao> users  = runner.select(selectorA, UserDao.MAPPER);
List<UserDao> admins = runner.select(selectorB, UserDao.MAPPER);

Page<UserDao> page = runner.selectPaginated(1, 10, selector, UserDao.MAPPER);
Optional<UserDao> one = runner.selectOne(selectorC, UserDao.MAPPER);
```

This keeps mapping logic in one place without coupling the entity to the ORM — `UserDao` remains a plain object, the mapper is just a static field.

---

## [Pagination](#table-of-contents)

```java
Page<UserDao> page = new Runner<UserDao>(connection)
        .selectPaginated(1, 10, selector, UserDao.class);

// or built from the entity; the dialect is read from the connection
Page<UserDao> admins = new Runner<UserDao>(connection)
        .selectPaginated(1, 10, UserDao.class, s -> s.where("role = :role", "role", "admin").orderBy("id", Order.ASC));

List<UserDao> users = page.getData();
```

The returned `Page<T>` includes pagination metadata alongside the data (shown here as JSON):

```json
{
  "data": [...],
  "currentPage": 1,
  "pageSize": 10,
  "count": 120,
  "totalPages": 12
}
```

Manual mapping is also supported in paginated queries:

```java
Page<UserDao> page = new Runner<UserDao>(connection)
        .selectPaginated(1, 10, selector, rs -> new UserDao(
                rs.getInt("id"),
                rs.getString("name"),
                rs.getString("email")
        ));
```

### [One result type: `Page<T>`](#table-of-contents)

Both `selectPaginated` (offset) and `selectCursor` (keyset) return a `Page<T>`, so the calling code does not care which style produced it:

```java
Page<UserDao> page = runner.selectPaginated(1, 10, selector, UserDao.class);
Page<UserDao> page = runner.selectCursor(10, cursor, selector, UserDao.class);

page.getData();        // List<UserDao>
page.getPageSize();
page.hasNext();        // works for both
```

Metadata that only makes sense for one style is `null` on the other:

| Method | Offset (`selectPaginated`) | Cursor (`selectCursor`) |
|---|---|---|
| `getCurrentPage()` | set | `null` |
| `getCount()`, `getTotalPages()` | set | `null`, unless you chain `withCount()` |
| `getNextCursor()` | `null` | set (`null` on the last page) |

Existing code keeps compiling: the offset result is an `OffsetPage<T>`, which still is a `Template<List<T>>`.

### [What each one returns](#table-of-contents)

Same type, different fields filled in. Offset (`selectPaginated`), page 2 of 12:

```json
{
  "data": [ ... 10 users ... ],
  "currentPage": 2,
  "pageSize": 10,
  "count": 120,
  "totalPages": 12,
  "nextCursor": null
}
```

Cursor (`selectCursor`), a page that is not the last one:

```json
{
  "data": [ ... 10 users ... ],
  "pageSize": 10,
  "nextCursor": "dDIwMjMtMTItMDFUMTI6MDg6MDBa.aTQy",
  "currentPage": null,
  "count": null,
  "totalPages": null
}
```

On the last cursor page `nextCursor` is `null`. The cursor token above is illustrative; treat it as opaque.

| Field | Offset | Cursor |
|---|---|---|
| `data` | yes | yes |
| `pageSize` | yes | yes |
| `hasNext()` | `currentPage < totalPages` | `nextCursor != null` |
| `currentPage` | yes | `null` |
| `count` | yes (runs a `COUNT(*)`) | `null` (no `COUNT`), or set with `withCount()` |
| `totalPages` | yes | `null`, or set with `withCount()` |
| `nextCursor` | `null` | token, or `null` on the last page |

For the frontend: with offset you can request any page number; with cursor you can only request the next page, by sending back the `nextCursor` of the previous response. Field names are the same in both, so a client can read `data`, `pageSize` and `hasNext` without knowing which style the backend used.

### [Offset or cursor?](#table-of-contents)

| | `selectPaginated` (offset) | `selectCursor` (keyset) |
|---|---|---|
| Jump to page N | Yes | No (next page only) |
| Total count / `totalPages` | Yes (runs a `COUNT(*)`) | Only if you chain `withCount()` |
| Cost on deep pages | Grows with the page (`OFFSET` scans and discards rows) | Constant |
| Rows change between requests | Can skip or repeat rows | Stable |
| Needs a unique `ORDER BY` | No | Yes |

Use offset for small/medium tables and UIs with page numbers. Use cursor for feeds, infinite scroll, exports and large tables. Both can coexist in the same project.

---

## [Cursor Pagination](#table-of-contents)

Offset pagination (`selectPaginated`) runs a `COUNT(*)` and an `OFFSET` that gets slower on deep pages, and can skip or repeat rows if data changes between requests. `selectCursor` uses **keyset pagination** instead: each page filters by the last row seen, so the cost is constant and no `COUNT` is executed.

```java
Selector selector = new Selector()
        .select("users", "id", "name", "email", "createdAt as \"createdAt\"")
        .orderBy("createdAt", Order.DESC)
        .orderBy("id", Order.DESC);    // always end with a unique column

Page<UserDao> page = new Runner<UserDao>(connection)
        .selectCursor(20, null, selector, UserDao.class);   // null = first page

page.getData();
page.hasNext();
String next = page.getNextCursor();   // opaque token, send it to the client

// next request: the same Selector can be reused, only the cursor changes
Page<UserDao> page2 = new Runner<UserDao>(connection)
        .selectCursor(20, next, selector, UserDao.class);
```

Manual mapping works too; the order columns must be in the SELECT list so JOrm can read them from the `ResultSet`:

```java
Page<UserDao> page = runner.selectCursor(20, cursor, selector, UserDao.MAPPER);
```

### [Optional total count](#table-of-contents)

Cursor pages do not run a `COUNT` by default, which is what keeps them cheap. When you need the total (for example to show "1,234 results"), opt in by chaining `withCount()` on the result:

```java
Page<UserDao> page = new Runner<UserDao>(connection)
        .selectCursor(20, null, selector, UserDao.class)
        .withCount();

page.getCount();       // total rows matching the query
page.getTotalPages();  // ceil(count / pageSize)
page.getCurrentPage(); // still null: cursor pages have no page number
```

**Recommended: count only on the first page.** The total rarely changes while a user scrolls, so pay for the `COUNT` once and let the client keep the number:

```java
CursorPage<UserDao> page = runner.selectCursor(20, cursor, selector, UserDao.class);

if (cursor == null)      // first page only
    page.withCount();    // later pages skip the extra COUNT(*)
```

- The count ignores the cursor: it is the size of the whole result set, so every page reports the same number.
- It costs one extra `COUNT(*)` per call, so avoid calling it on every request.
- It runs on the same `Connection` as the `Runner`, so call it before closing the connection.
- The total is a snapshot and can drift if rows change while the user paginates.

Things to know:

- A `Selector` is mutable and not thread-safe. Reusing it across pages of one request flow is fine, but build it per request rather than sharing one instance between threads.
- Use `Order.ASC` / `Order.DESC` (`io.github.str4ng3r.common.Order`); the older `orderBy(column, boolean descending)` still works. Each column keeps its own direction in the cursor filter.
- The `ORDER BY` must end with a unique column (usually the `@Id`), otherwise rows with equal sort values can be skipped or repeated. Order columns must be `NOT NULL`.
- Columns can mix `ASC`/`DESC`. Qualifiers (`u.createdAt`) are fine; with auto mapping the column name must match the entity field name.
- UUID keys work: PostgreSQL native `uuid` (mapped to `UUID` or `String`), and MySQL `CHAR(36)` / Oracle `VARCHAR2(36)` (mapped to `UUID` or `String`). JOrm looks at the real column type to bind the cursor value correctly. A UUID is random, so use it only as the last tiebreaker (`.orderBy("createdAt", Order.DESC).orderBy("id", Order.DESC)`) unless you do not care about a meaningful order (or use UUIDv7, which is time-ordered). Binary storage (`BINARY(16)` / `RAW(16)`) is not covered by the cursor.
- Works on PostgreSQL, MySQL and Oracle (`LIMIT n` / `FETCH FIRST n ROWS ONLY`). Create an index on the `ORDER BY` columns for best results.
- The cursor is Base64url text, not signed. Values are always bound as parameters, so a tampered cursor cannot inject SQL; it can only change which rows are returned.
- Tradeoffs: no "jump to page N", and no total count unless you chain `withCount()`. Use `selectPaginated` when you need page numbers.
- Soft-deleted rows are excluded the same way as in every other query.

---

## [Insert / Update (Upsert)](#table-of-contents)

`insert()` behaves as an upsert — if the entity has a non-null `@Id`, JOrm checks if the record exists first:

- Record **exists** → `UPDATE`
- Record **does not exist** → `INSERT`

```java
// INSERT — no id set
UserDao user = new UserDao();
user.setName("Alice");
user.setEmail("alice@example.com");
user.setRole("user");

new Runner<UserDao>(connection)
        .insert(UserDao.class, user);
```

```java
// UPSERT — id is set, JOrm checks first
UserDao user = new UserDao();
user.setId(1);
user.setName("Updated Name");

new Runner<UserDao>(connection)
        .insert(UserDao.class, user);
```

> **Note:** When an `@Id` is present, JOrm performs a `SELECT` before deciding between INSERT and UPDATE.
> Avoid using this pattern in tight loops or batch scenarios — use `insert(clazz, list, batchSize)` instead.

`@CreatedAt` is set automatically on insert. `@UpdatedAt` is set automatically on update.

---

## [Batch Insert](#table-of-contents)

Insert large collections efficiently with a configurable batch size:

```java
List<UserDao> users = buildUserList(); // any size

new Runner<UserDao>(connection)
        .insert(UserDao.class, users, 50); // flush every 50 rows
```

JOrm handles partial commits automatically — if the list size is not a multiple of `batchSize`, the remaining records are committed at the end.

---

## [UPDATE](#table-of-contents)

Use the `Update` builder for explicit updates with full control:

```java
new Runner<Void>(connection)
        .update(
                new Update()
                        .from("users")
                        .setColumnsValuesToUpdate(p -> p.put("name", "Updated Name"))
                        .where("id = :id", p -> p.put("id", 1))
        );
```

### [Excluding columns](#table-of-contents)

`excludeColumns(...)` removes columns from the generated `SET` clause, even if you added them to the value map. This is handy when you build the column map generically but want to keep certain fields untouched (for example, never overwrite `password`):

```java
new Runner<Void>(connection)
        .update(
                new Update()
                        .from("users")
                        .excludeColumns("password") // never updated
                        .setColumnsValuesToUpdate(p -> {
                            p.put("name", "Ana");
                            p.put("password", "secret"); // dropped from SET
                        })
                        .where("id = :id", p -> p.put("id", 1))
        );
// UPDATE users SET name = ? WHERE id = ?
// parameters: [Ana, 1]   (password is excluded)
```

---

## [DELETE](#table-of-contents)

### [Query Builder](#table-of-contents)

```java
Runner<Void> runner = new Runner<>(connection);

runner.delete(new Delete().from("users").where("id = :id", "id", 1));      // soft delete when the entity has @DeletedAt
runner.hardDelete(new Delete().from("users").where("id = :id", "id", 1));  // always a real DELETE
```

### [Entity](#table-of-contents)

```java
UserDao user = new UserDao();
user.setId(1);

new Runner<UserDao>(connection).delete(user);       // soft delete by @Id
new Runner<UserDao>(connection).hardDelete(user);   // real DELETE by @Id
```

`delete(x, boolean hardDelete)` still works but is deprecated: a bare `true` or `false` says nothing to whoever reads the call.

---

## [Soft Delete](#table-of-contents)

Add `@DeletedAt` to your entity and JOrm handles the rest transparently.

```java
@DeletedAt
Timestamp deletedAt;
```

`delete(...)` then executes an UPDATE instead of DELETE (use `hardDelete(...)` to really remove the row):

```sql
UPDATE users SET deletedAt = NOW() WHERE id = ?
```

Soft-deleted records are **excluded by default** from all queries (`select`, `selectOne`, `findById` and the paginated ones), on `Runner` and on `Jorm`. To include them:

```java
List<UserDao> all = new Runner<UserDao>(connection)
        .withDeleted(true)
        .select(selector, UserDao.class);

// with Jorm, on one of its pooled connections
try (Connection c = jorm.connection()) {
    List<UserDao> everything = new Runner<UserDao>(c).withDeleted(true).select(UserDao.class);
}
```

`insert` of an entity whose `@Id` belongs to a soft-deleted row updates that row; it does not create a second one.

---

## [Dynamic Query Builder](#table-of-contents)

Build queries conditionally without string concatenation:

```java
public static Selector userQuery(String name, String lastName, String postalCode) {

    Selector selector = new Selector()
            .select("users as u", "u.id", "u.name", "u.email", "u.role")
            .join(Join.LEFT,  "userAddress as ua", "u.id = ua.userId")
            .join(Join.INNER, "addresses as a",    "a.id = ua.addressId");

    if (name != null)
        selector.andWhere("u.name LIKE CONCAT('%', :name, '%')", "name", name);

    if (lastName != null)
        selector.andWhere("u.lastName LIKE CONCAT('%', :lastName, '%')", "lastName", lastName);

    if (postalCode != null)
        selector.andWhere("a.cp = :cp", "cp", postalCode);

    return selector;
}
```

All parameters are bound as named parameters — no string interpolation, no SQL injection risk.

---

## [WHERE IN](#table-of-contents)

Bind a `Collection` to a named parameter and JOrm expands it to one `?` per element automatically:

```java
Selector selector = new Selector()
        .select("users", "id", "name", "email")
        .where("id IN (:ids)", "ids", Arrays.asList(1, 2, 3));

List<UserDao> users = new Runner<UserDao>(connection)
        .select(selector, UserDao.class);
// SELECT id, name, email FROM users WHERE id IN (?,?,?)
// parameters: [1, 2, 3]
```

A single-element collection works the same way, expanding to a single placeholder. Values are always bound as parameters — never concatenated into the SQL.

---

## [Transactions](#table-of-contents)

JOrm provides full transaction support directly on the `Runner`. All operations share the same `Connection`, so wrapping them in a transaction is straightforward.

### [Automatic — callback style (recommended)](#table-of-contents)

The `transaction()` method handles commit and rollback for you:

```java
new Runner<Void>(connection)
        .transaction(runner -> {
            runner.insert(UserDao.class, user);
            runner.insert(OrderDao.class, order);
            // any exception here triggers automatic rollback
        });
```

If the callback throws, JOrm calls `rollback()` and rethrows the exception wrapped in `SQLException`. If it succeeds, JOrm calls `commit()` automatically.

### [With isolation level](#table-of-contents)

```java
new Runner<Void>(connection)
        .transaction(Runner.ISOLATION.SERIALIZABLE, runner -> {
            runner.insert(UserDao.class, user);
            runner.update(new Update()...);
        });
```

Available isolation levels:

| Level | Constant |
|---|---|
| None | `ISOLATION.NONE` |
| Read Uncommitted | `ISOLATION.READ_UNCOMMITTED` |
| Read Committed | `ISOLATION.READ_COMMITTED` |
| Repeatable Read | `ISOLATION.REPEATABLE_READ` |
| Serializable | `ISOLATION.SERIALIZABLE` |

### [Manual control](#table-of-contents)

For more granular control you can manage the transaction lifecycle yourself:

```java
Runner<Void> runner = new Runner<>(connection);
runner.beginTransaction();

try {
    runner.insert(UserDao.class, user);
    runner.update(new Update()...);
    runner.commit();
} catch (Exception e) {
    runner.rollback();
    throw e;
}
```

### [Example: several steps, one transaction](#table-of-contents)

A batch of sales is waiting in `sales_pool`. In one transaction the code reads the amounts, calculates the average in Java, saves it in `sales_summary` and takes the batch out of the pool. This one uses [`Jorm`](#let-jorm-manage-the-connections-pool-and-read-replicas), which commits when the lambda returns and rolls back when it throws; with your own connection, use `Runner.transaction` the same way.

```java
public double processBatch(Jorm jorm, String batch) {
    return jorm.transaction(tx -> {

        // 1. read the amounts of the batch
        List<SaleDao> sales = tx.select(
                new Selector().select("sale_amounts", "amount").where("batch = :batch", "batch", batch),
                SaleDao.class);
        if (sales.isEmpty())
            throw new IllegalStateException("Batch " + batch + " has no sales");

        // 2. calculate in Java
        double sum = 0;
        for (SaleDao sale : sales) sum += sale.getAmount();
        double average = sum / sales.size();

        // 3. save the summary
        tx.insert(SalesSummaryDao.class,
                new SalesSummaryDao(batch, average, sales.size()));

        // 4. take the batch out of the pool
        int removed = tx.hardDelete(new Delete().from("sales_pool").where("batch = :batch", "batch", batch));
        if (removed != 1)
            throw new IllegalStateException("Batch " + batch + " was not in the pool");

        return average;
    });
}
```

**If any step fails, the whole transaction is rolled back, as `ROLLBACK` does in SQL.** Here, a batch with sales that is not in the pool fails at step 4: the summary inserted in step 3 is undone as well, and the caller gets that same `IllegalStateException`. Nothing is left half done: either the summary is saved *and* the batch leaves the pool, or neither happens.

---

## [Migrations](#table-of-contents)

A migration is a class with `up()` and `down()`, its name ends with a
millisecond timestamp (that is the execution order), and applied migrations are recorded in a
`migrations` table that JOrm creates on first use. PostgreSQL, MySQL and Oracle are detected from the connection.

### [Create an empty migration](#table-of-contents)

From the terminal, in the root of your Maven project (needs `jorm.migrations.package` in [`jorm.properties`](#configuration-file-and-command-line)):

```bash
mvn -q compile exec:java \
  -Dexec.mainClass=io.github.str4ng3r.migration.MigrationCli \
  -Dexec.args="create SeedRoles"
```

`scripts/jorm-migrate.sh` in this repository wraps that command, so you can copy it into your project and run `./jorm-migrate.sh create SeedRoles` (it also takes `generate`, `run`, `revert` and `show`; set `JORM_CONFIG=/path/to/file.properties` to use another config file). Either way it writes `SeedRoles1734486834000.java` in the configured directory.

From code:

```java
MigrationGenerator.create("SeedRoles", Paths.get("src/main/java/app/migrations"), "app.migrations");
// writes SeedRoles1734486834000.java
```

```java
public class SeedRoles1734486834000 implements Migration {
    @Override
    public void up(MigrationContext ctx) throws Exception {
        ctx.execute("INSERT INTO roles (name) VALUES (?)", "admin");
    }

    @Override
    public void down(MigrationContext ctx) throws Exception {
        ctx.execute("DELETE FROM roles WHERE name = ?", "admin");
    }
}
```

### [Generate from your entities](#table-of-contents)

`generate` compares the `@Entity` classes with the live database and writes a migration with the difference:

```java
Path file = MigrationGenerator.generate(connection, "CreateUsers",
        Paths.get("src/main/java/app/migrations"), "app.migrations",
        UserDao.class, OrderDao.class);
// null when the database already matches the entities
```

`MigrationGenerator.diff(connection, entities...)` returns the same SQL (`getUp()` / `getDown()`) without writing a file.

What it does and does not do:

- Missing tables become `CREATE TABLE`; missing columns become `ALTER TABLE ... ADD`.
- It never drops or alters anything. Removed fields, renames and type changes need a hand-written migration (`create`).
- Review the generated file before running it. The Java-to-SQL type mapping uses defaults (`String` becomes `VARCHAR(255)`, `BigDecimal` becomes `(38,10)`); edit the SQL if you need something else.
- `@Id` of type `Integer`/`Long`/`Short` becomes an auto-generated primary key (`SERIAL`, `AUTO_INCREMENT`, `GENERATED BY DEFAULT AS IDENTITY`). Other id types are a plain `NOT NULL PRIMARY KEY`.
- `@CreatedAt` / `@UpdatedAt` columns get `DEFAULT CURRENT_TIMESTAMP`. Other columns are nullable.
- Indexes, foreign keys and unique constraints are not generated; add them in a hand-written migration.

### [Run and revert](#table-of-contents)

```java
MigrationRunner migrations = new MigrationRunner(connection);

migrations.run(new CreateUsers1734486834000(), new SeedRoles1734486900000()); // pending ones, in order
migrations.pending(list);   // names not applied yet
migrations.applied();       // names applied, oldest first
migrations.revert(list);    // reverts the most recent one, returns its name (null if none)
```

- Running twice is safe: applied migrations are skipped.
- Each migration runs in its own transaction together with its row in `migrations`. If it fails, it is rolled back, an `SQLException` naming it is thrown and the following ones do not run.
- PostgreSQL rolls DDL back. MySQL and Oracle commit DDL implicitly, so a failing migration can leave partial changes there; keep one logical change per migration.
- Migrations are not coordinated between processes. Run them from one place at startup, not from every Lambda or replica at once.
- Use a connection you own, as with `Runner.transaction`. Do not run it inside a Spring `@Transactional` method.

### [Example: refactoring a table](#table-of-contents)

A migration can use the same query builders as the rest of your code. This one moves the inactive orders out of `orders` into `orders_archive`, deletes them from the original table, and only then drops the `status` column that nothing needs anymore.

The archive entity keeps the original id in its own column, because `Runner.insert` generates a new `@Id`:

```java
@Entity(name = "orders_archive")
public class OrderArchiveDao {
    @Id      Integer id;
    @Column  Integer orderId;   // id the row had in "orders"
    @Column  String name;
    // constructors and getters omitted
}
```

`OrderDao` maps `orders` (`id`, `name`, `status`) and `OrderSummaryDao` maps the same table without `status`:

```java
public class ArchiveInactiveOrders1800000000010 implements Migration {

    @Override
    public void up(MigrationContext ctx) throws Exception {
        Connection c = ctx.getConnection();

        // 1. destination table, generated from its entity
        for (String sql : MigrationGenerator.diff(c, OrderArchiveDao.class).getUp())
            ctx.execute(sql);

        // 2. copy the inactive orders
        List<OrderSummaryDao> inactive = new Runner<OrderSummaryDao>(c).select(
                new Selector()
                        .select("orders", "id", "name")
                        .where("status = :status", p -> p.put("status", "inactive"))
                        .orderBy("id", Order.ASC),
                OrderSummaryDao.class);
        Runner<OrderArchiveDao> archive = new Runner<>(c);
        for (OrderSummaryDao row : inactive)
            archive.insert(OrderArchiveDao.class, new OrderArchiveDao(row.getId(), row.getName()));

        // 3. delete them from the original, checking that nothing else was touched
        int deleted = new Runner<OrderSummaryDao>(c).hardDelete(
                new Delete().from("orders").where("status = :status", "status", "inactive"));
        if (deleted != inactive.size())
            throw new IllegalStateException("Copied " + inactive.size() + " rows but deleted " + deleted);

        // 4. nothing needs the column anymore
        ctx.execute("ALTER TABLE orders DROP COLUMN status");
    }

    @Override
    public void down(MigrationContext ctx) throws Exception {
        Connection c = ctx.getConnection();

        ctx.execute("ALTER TABLE orders ADD status VARCHAR(255)");
        // the rows that stayed in the table were the active ones
        SqlParameter markActive = new Update().from("orders")
                .setColumnsValuesToUpdate(v -> v.put("status", "active"))
                .where("status IS NULL", p -> { })
                .getSqlAndParameters();
        ctx.execute(markActive.getSql(), markActive.getListParameters().toArray());

        // move the archived rows back, keeping their original ids
        List<OrderArchiveDao> archived = new Runner<OrderArchiveDao>(c).select(
                new Selector().select("orders_archive", "orderId", "name").orderBy("orderId", Order.ASC),
                OrderArchiveDao.class);
        for (OrderArchiveDao row : archived) {
            String sql = new Insert("OrderDao").setTable("orders")
                    .setColumns("id", "name", "status")
                    .setValues(row.getOrderId(), row.getName(), "inactive")
                    .getSql();
            ctx.execute(sql, row.getOrderId(), row.getName(), "inactive");
        }

        ctx.execute("DROP TABLE orders_archive");
    }
}
```

Things this example shows:

- `ctx.getConnection()` gives the migration's own transaction, so every `Runner` call inside it commits or rolls back together with the migration.
- The row count is checked before dropping anything. If it does not match, the exception rolls everything back (on MySQL and Oracle the DDL steps cannot be rolled back, which is why the check comes first).
- `down` uses the `Insert` builder through `ctx.execute` to keep the original ids, which `Runner.insert` would not do.
- Order matters: copy, then delete, then drop the column. Doing it in the reverse order loses the data.

### [Configuration file and command line](#table-of-contents)

A `jorm.properties` file on the classpath says where the migrations are and whether they run when the application starts:

```properties
# package scanned for Migration classes (required)
jorm.migrations.package=app.migrations
# where create / generate write the .java files (default: src/main/java/<package>)
jorm.migrations.directory=src/main/java/app/migrations
# run the pending migrations when the application starts (default: false)
jorm.migrations.run-on-startup=false
# entities compared with the database by "generate"
jorm.entities=app.UserDao,app.OrderDao
# only needed by the command line
jorm.datasource.url=jdbc:postgresql://localhost:5432/mydb
jorm.datasource.username=user
jorm.datasource.password=${DB_PASS}
```

- Values can use `${NAME}`, read from environment variables or system properties, so passwords stay out of the file.
- Use another file with `-Djorm.config=/path/to/file.properties`.

**On startup.** Call it once when your application boots (a `main`, a Spring `@PostConstruct`, the Lambda static initializer). It runs the pending migrations only if `run-on-startup=true`, and does nothing otherwise:

```java
List<String> executed = Migrations.runOnStartup(connection);
```

**With a command.** Leave `run-on-startup=false` and run the migrations when you decide:

```bash
java -cp "app.jar:drivers/*" io.github.str4ng3r.migration.MigrationCli run
```

| Command | What it does |
|---|---|
| `run` | Applies the pending migrations |
| `revert` | Reverts the most recent migration |
| `show` | Lists migrations: `[X]` applied, `[ ]` pending |
| `create NAME` | Writes an empty migration |
| `generate NAME` | Writes a migration with the difference between `jorm.entities` and the database |

The exit code is 0 on success and 1 on error, so it works in CI and deploy scripts. The JDBC driver must be on the classpath.

You can also load the migrations yourself: `MigrationLoader.fromPackage("app.migrations")` returns the list that `MigrationRunner.run`, `revert` and `pending` take.

Things to know:

- Migrations are compiled classes, not files read at run time. After `create` or `generate`, compile the project before `run`.
- The scan covers the configured package only (not its subpackages), in a directory or inside a jar. Each class needs a no-arg constructor. Classes that do not implement `Migration` are ignored.
- A package that is not on the classpath fails with an error instead of silently running nothing.
- `run-on-startup` in several replicas or Lambdas at once is not coordinated. Prefer the command from your deploy pipeline in that case.

---

## [Concurrency & Connection Management](#table-of-contents)

By default JOrm operates directly on a raw JDBC `Connection` — it never opens or closes it, it only uses it. This keeps the library tiny and predictable, but it means **connection lifecycle and concurrency are your responsibility**. If you would rather not manage them, [let JOrm do it](#let-jorm-manage-the-connections-pool-and-read-replicas) with the built-in pool, configured from `jorm.properties`.

### [The threading model in one rule](#table-of-contents)

> **A `Runner` and its `Connection` are not thread-safe. Use one `Runner` (and one `Connection`) per thread / per request.**

What *is* safe to share across threads:

- The entity registry and reflection cache (`ConcurrentHashMap`, populated idempotently)
- The global [Metrics](#metrics) singleton

What is **not** safe to share:

- A `Runner` instance — it holds mutable per-instance state (`alias`, `withDeleted`, `hardDelete`, transaction flags)
- A `java.sql.Connection` — JDBC connections are single-threaded by contract, and transactions mutate `autoCommit` on the connection

So in any concurrent application you should pull a fresh connection from a **connection pool** for each unit of work, wrap it in a `Runner`, and release it when done. Creating a `Runner` is cheap — it's just a thin wrapper.

### [Let JOrm manage the connections (pool and read replicas)](#table-of-contents)

Put the connection in `jorm.properties` (the same file the [migrations](#configuration-file-and-command-line) use) and JOrm opens, pools and closes the connections for you. No new dependency: the pool is part of the jar.

```properties
jorm.datasource.url=jdbc:mysql://primary.db:3306/app
jorm.datasource.username=app
jorm.datasource.password=${DB_PASS}

# optional
jorm.datasource.pool.max-size=10          # connections per node (default 10)
jorm.datasource.pool.timeout-ms=30000     # wait for a free connection (default 30000)
jorm.datasource.driver=com.mysql.cj.jdbc.Driver   # only if your driver is not auto-registered
```

Create one `Jorm` when the application starts, share it between threads, and close it when the application stops. It has the same methods as `Runner`: each call takes a free connection from the pool, runs the statement and gives the connection back.

```java
Jorm jorm = Jorm.fromProperties();      // reads jorm.properties

List<UserDao> admins    = jorm.select(UserDao.class, s -> s.where("role = :role", "role", "admin"));
Optional<UserDao> user  = jorm.findById(UserDao.class, 1);
List<UserDao> users     = jorm.select(selector, UserDao.class);
Page<UserDao> page      = jorm.selectPaginated(1, 10, selector, UserDao.class);
jorm.insert(UserDao.class, newUser);
jorm.update(update);
jorm.delete(delete);                    // soft delete; hardDelete(delete) for a real DELETE

jorm.close();                           // on shutdown
```

| Method | Node |
|---|---|
| `select`, `selectOne`, `findById`, `selectPaginated`, `selectCursor` | a replica (round robin), or the primary when there are none |
| `insert`, `update`, `delete`, `hardDelete` | primary; each statement auto-commits |
| `primary().select(...)` (and the rest) | primary, for a read that must see a write you just made |
| `transaction(tx -> ...)` / `inTransaction(tx -> ...)` | primary, one connection for the whole lambda |
| `connection()` / `readConnection()` | a pooled connection you close yourself, e.g. for a `MigrationRunner` |

The type goes in each call (`jorm.select(selector, UserDao.class)`), so one `Jorm` serves every entity. Manual mapping works as with `Runner`: `jorm.select(selector, UserDao.MAPPER)`.

**Transactions.** Separate calls use separate connections, so they are not atomic together. Put the statements that must commit or roll back together in `transaction`. Its `tx` has the same methods, all on the connection of the transaction:

```java
jorm.inTransaction(tx -> {              // commit when it returns, rollback when it throws
    tx.insert(UserDao.class, user);
    tx.insert(OrderDao.class, order);
});

jorm.transaction(Runner.ISOLATION.SERIALIZABLE, tx -> { ... });   // with an isolation level
```

`transaction` returns what the lambda returns; `inTransaction` is the same for a lambda that returns nothing. Do not keep `tx` after the lambda ends. `tx.connection()` gives the raw `Connection` of the transaction for plain JDBC (do not close or commit it).

**Errors are unchecked.** `Jorm` and `tx` throw `JormException` (a `RuntimeException`) instead of `SQLException` and the query builder exceptions, so methods that use them need no `throws` clause. The database error is kept as the cause:

```java
try {
    jorm.insert(UserDao.class, user);
} catch (JormException e) {
    SQLException sql = e.getSQLException();   // null when the error did not come from the database
    if (sql != null && "23505".equals(sql.getSQLState())) { /* duplicate key (PostgreSQL) */ }
}
```

Inside `transaction`, an unchecked exception thrown by your lambda (for example an `IllegalStateException`) rolls the transaction back and reaches the caller unchanged; a checked one is wrapped in a `JormException`. `Runner` keeps its checked exceptions, so existing code that uses it does not change.

### [Returning a value: a payload built from several queries](#table-of-contents)

A method that needs several queries can call `jorm` several times and build the object from the results:

```java
public class BatchReport {
    // batch, summary (may be null), sales, batchesWaiting; constructor and getters omitted
}

public BatchReport report(Jorm jorm, String batch) {
    SalesSummaryDao summary = jorm.selectOne(SalesSummaryDao.class, s -> s.where("batch = :batch", "batch", batch))
            .orElse(null);

    List<SaleDao> sales = jorm.select(SaleDao.class, s -> s.where("batch = :batch", "batch", batch));

    int waiting = jorm.select(SalesPoolDao.class).size();

    return new BatchReport(batch, summary, sales, waiting);
}
```

Each call takes and returns its own connection and sees the data committed at the moment it runs. When the parts of the payload must agree with each other while other transactions are writing, build it inside `transaction` and return it from the lambda. It runs on one connection, sees what the same transaction just wrote, and is returned only if the transaction commits:

```java
BatchReport report = jorm.transaction(Runner.ISOLATION.REPEATABLE_READ, tx -> {
    tx.insert(SalesPoolDao.class, new SalesPoolDao("NEXT"));
    int waiting = tx.select(SalesPoolDao.class).size();
    return new BatchReport("NEXT", null, new ArrayList<>(), waiting);
});
```

`REPEATABLE_READ` is available on PostgreSQL and MySQL; Oracle offers `READ_COMMITTED` and `SERIALIZABLE`. A transaction always uses the primary node, not a replica.

**Read replicas (cluster).** Databases such as MySQL (or Aurora/RDS) have one node that accepts writes and several read-only nodes. List the read nodes and the selects spread over them; writes and transactions always go to the primary:

```properties
jorm.datasource.url=jdbc:mysql://primary.db:3306/app
jorm.datasource.replicas=jdbc:mysql://replica1.db:3306/app,jdbc:mysql://replica2.db:3306/app

# optional
jorm.datasource.replicas-username=readonly          # default: the primary's username
jorm.datasource.replicas-password=${DB_READ_PASS}   # default: the primary's password
jorm.datasource.replica-retry-ms=10000              # how long a replica that failed is skipped (default 10000)
jorm.datasource.fallback-to-primary=true            # read from the primary when no replica works (default true)
```

- Each node has its own pool of `pool.max-size` connections.
- Replicas are used in turn. One that fails to connect is skipped for `replica-retry-ms` and then tried again. A replica that is only busy (pool full) is not marked as failed.
- When no replica is available the read goes to the primary. With `fallback-to-primary=false` it fails instead, and the replicas are tried even inside the retry window.
- Replicas can lag behind the primary. A read that must see a write you just made belongs in `jorm.primary().select(...)` or in a `transaction`.
- Reads on a replica use `Connection.setReadOnly(true)`, so a write attempted there fails on engines that enforce it (PostgreSQL, MySQL).
- With no `replicas` configured, selects use the primary and the connection stays writable.
- `selectCursor(...).withCount()` takes its own connection for the `COUNT`, since the one of the page is already back in the pool.
- A replica list is static. Cluster endpoints that already balance by DNS (Aurora reader endpoint, RDS Proxy) can go in `jorm.datasource.replicas` as a single URL. Promoting a new primary after a failover is not handled: point `url` at an endpoint that follows the primary.

**What the pool does.** A connection comes back to the pool when the call or the transaction ends, and an unfinished transaction is rolled back and auto-commit and read-only are restored, so the next user gets a clean one. Idle connections that rested for a few seconds are validated before reuse and replaced if dead. It does not have max lifetime, connection leak detection or metrics: for that, keep using HikariCP and pass its connections to `Runner`, as below.

**Migrations.** `Migrations.runOnStartup(jorm)` takes a connection from the primary and applies the pending migrations if `jorm.migrations.run-on-startup=true`.

**Lambda.** Set `jorm.datasource.pool.max-size=1` and build the `Jorm` in a static field so warm invocations reuse it.

**Spring.** Expose it as a bean that closes with the context. Do not use it inside `@Transactional` methods: `Jorm` manages its own transactions on its own connections.

```java
@Bean(destroyMethod = "close")
public Jorm jorm() {
    return Jorm.fromProperties();
}
```

### [Plain JDBC](#table-of-contents)

Use a pool (HikariCP is the recommended choice — small, fast, and aligned with JOrm's philosophy) and grab one connection per operation. The try-with-resources block returns the connection to the pool automatically:

```java
// Once, at application startup — a single shared pool
HikariConfig config = new HikariConfig();
config.setJdbcUrl("jdbc:postgresql://localhost:5432/mydb");
config.setUsername("user");
config.setPassword("pass");
config.setMaximumPoolSize(10);
HikariDataSource dataSource = new HikariDataSource(config);
```

```java
// Per operation / per thread — never share this connection
try (Connection conn = dataSource.getConnection()) {
    List<UserDao> users = new Runner<UserDao>(conn)
            .select(selector, UserDao.class);
} // connection is returned to the pool here
```

> Do **not** cache a single `Connection` in a static field and reuse it from multiple threads. Always take one from the pool per unit of work.

### [Spring](#table-of-contents)

Spring already manages a pooled `DataSource` (HikariCP by default). Inject it and open a connection per operation. Let Spring's `DataSourceUtils` hand you the connection so JOrm participates in Spring-managed transactions when present:

```java
@Repository
public class UserRepository {

    private final DataSource dataSource;

    public UserRepository(DataSource dataSource) {
        this.dataSource = dataSource;
    }

    public List<UserDao> findAll(Selector selector) throws SQLException {
        // DataSourceUtils returns the transaction-bound connection if one exists,
        // otherwise a fresh pooled connection.
        Connection conn = DataSourceUtils.getConnection(dataSource);
        try {
            return new Runner<UserDao>(conn).select(selector, UserDao.class);
        } finally {
            // Releases to the pool only if it's not bound to an active transaction.
            DataSourceUtils.releaseConnection(conn, dataSource);
        }
    }
}
```

For write paths you can rely on Spring's declarative transactions and let JOrm run inside them:

```java
@Transactional
public void createUser(UserDao user) throws SQLException {
    Connection conn = DataSourceUtils.getConnection(dataSource);
    try {
        new Runner<UserDao>(conn).insert(UserDao.class, user);
        // Spring commits/rolls back the transaction; don't call commit() here.
    } finally {
        DataSourceUtils.releaseConnection(conn, dataSource);
    }
}
```

> When running inside a Spring `@Transactional` method, let **Spring** own commit/rollback. Use JOrm's own `transaction(...)` / `beginTransaction()` only when you are managing the connection yourself (plain JDBC, no Spring transaction manager).

#### Using JOrm in a `@Service`

The `@Repository` pattern above is not the only option. Inside a `@Service` you have three valid approaches depending on **who owns the transaction**.

**Option A — `@Service` + Spring `@Transactional` (Spring owns the transaction).**
The idiomatic choice when you already use Spring's transactional stack. Take the connection with `DataSourceUtils` so every operation joins the same Spring-managed transaction, and let Spring commit/rollback. Do **not** call `commit()`/`rollback()` yourself.

```java
@Service
public class UserService {

    private final DataSource dataSource;

    public UserService(DataSource dataSource) {
        this.dataSource = dataSource;
    }

    @Transactional
    public void register(UserDao user, OrderDao firstOrder) throws SQLException {
        Connection conn = DataSourceUtils.getConnection(dataSource);
        try {
            new Runner<UserDao>(conn).insert(UserDao.class, user);
            new Runner<OrderDao>(conn).insert(OrderDao.class, firstOrder);
            // No commit/rollback here — Spring does it when the method returns.
            // Any thrown exception triggers an automatic rollback.
        } finally {
            DataSourceUtils.releaseConnection(conn, dataSource);
        }
    }

    @Transactional(readOnly = true)
    public List<UserDao> findAll(Selector selector) throws SQLException {
        Connection conn = DataSourceUtils.getConnection(dataSource);
        try {
            return new Runner<UserDao>(conn).select(selector, UserDao.class);
        } finally {
            DataSourceUtils.releaseConnection(conn, dataSource);
        }
    }
}
```

Use this when a transaction spans multiple repositories/services, or when you mix JOrm with JPA/`JdbcTemplate` in the same transaction.

**Option B — `@Service` without `@Transactional` (JOrm owns the transaction).**
If you'd rather not depend on Spring's transaction manager, pull a connection from the pool and use JOrm's own `transaction(...)`. Here JOrm commits/rolls back.

```java
@Service
public class UserService {

    private final DataSource dataSource;

    public UserService(DataSource dataSource) {
        this.dataSource = dataSource;
    }

    public void register(UserDao user, OrderDao firstOrder) throws SQLException {
        try (Connection conn = dataSource.getConnection()) {   // pooled connection
            new Runner<Void>(conn).transaction(runner -> {
                runner.insert(UserDao.class, user);
                runner.insert(OrderDao.class, firstOrder);
                // any exception here triggers automatic rollback
            });
        }
    }

    // With an isolation level
    public void registerSerializable(UserDao user) throws SQLException {
        try (Connection conn = dataSource.getConnection()) {
            new Runner<Void>(conn).transaction(Runner.ISOLATION.SERIALIZABLE, runner -> {
                runner.insert(UserDao.class, user);
            });
        }
    }
}
```

Here you use `dataSource.getConnection()` directly (not `DataSourceUtils`), because you are **not** inside a Spring transaction. Do not combine this with `@Transactional` on the same method — you'd have two transaction managers fighting over the same connection.

**Option C — read-only `@Service`, no explicit transaction.**
Simple reads need no transaction at all. Just take a connection per operation and close it.

```java
@Service
public class UserService {

    private final DataSource dataSource;

    public UserService(DataSource dataSource) {
        this.dataSource = dataSource;
    }

    public List<UserDao> findByRole(String role) throws SQLException {
        Selector selector = new Selector()
                .select("users", "id", "name", "email", "role")
                .where("role = :role", p -> p.put("role", role));

        try (Connection conn = dataSource.getConnection()) {
            return new Runner<UserDao>(conn).select(selector, UserDao.class);
        }
    }
}
```

**Choosing between them:**

| Situation | Option | Who commits/rolls back | How to get the connection |
|---|---|---|---|
| Transaction spanning several repos/services, or mixed with JPA/`JdbcTemplate` | A (`@Transactional`) | Spring | `DataSourceUtils.getConnection` |
| Transaction contained in one method, no Spring tx manager | B (`transaction(...)`) | JOrm | `dataSource.getConnection()` |
| Read-only | C | nobody (autocommit) | `dataSource.getConnection()` |

The one rule that never changes: **one `Connection` per operation/thread, taken from the pool** (Spring gives you HikariCP by default). Never share a `Runner` or a `Connection` across threads.

### [AWS Lambda / Serverless](#table-of-contents)

Serverless changes the trade-offs. Each Lambda execution environment handles **one request at a time**, and many short-lived containers can hammer the database with connections simultaneously. The goals are: minimize cold-start cost and avoid exhausting database connections.

Recommendations:

- **Keep the pool tiny** — a Lambda container serves one request at a time, so `maximumPoolSize = 1` (at most 2) is usually right. A large pool per container multiplied by hundreds of concurrent containers will exhaust the database.
- **Initialize the pool/connection outside the handler** so it is reused across warm invocations instead of being recreated on every request.
- **Prefer a proxy for scale** — if you run many concurrent Lambdas, put **Amazon RDS Proxy** (or your provider's equivalent) in front of the database to pool and multiplex connections centrally.

```java
public class Handler implements RequestHandler<Request, Response> {

    // Created once per container (cold start), reused on warm invocations.
    private static final HikariDataSource DATA_SOURCE = buildDataSource();

    private static HikariDataSource buildDataSource() {
        HikariConfig config = new HikariConfig();
        config.setJdbcUrl(System.getenv("DB_URL"));
        config.setUsername(System.getenv("DB_USER"));
        config.setPassword(System.getenv("DB_PASS"));
        config.setMaximumPoolSize(1);   // one request per container at a time
        config.setConnectionTimeout(2000);
        return new HikariDataSource(config);
    }

    @Override
    public Response handleRequest(Request request, Context context) {
        try (Connection conn = DATA_SOURCE.getConnection()) {
            List<UserDao> users = new Runner<UserDao>(conn)
                    .select(buildSelector(request), UserDao.class);
            return Response.ok(users);
        } catch (SQLException e) {
            throw new RuntimeException(e);
        }
    }
}
```

JOrm's near-zero startup cost (no reflection scanning at boot, no proxy generation, no context initialization) is what makes this pattern viable in cold-start-sensitive environments — the only meaningful setup cost is the connection/pool itself.

---

## [Relationships (OneToMany / ManyToOne)](#table-of-contents)

JOrm does not provide `@OneToMany` or `@ManyToOne` annotations. This is a deliberate design decision.

Relationship loading introduces:
- Implicit N+1 queries
- Opaque lazy/eager loading behavior
- Complex lifecycle management

Instead, JOrm encourages you to model relationships **explicitly** with joins and manual or auto mapping:

```java
// Fetch users with their address in a single query
Selector selector = new Selector()
        .select("users as u",
                "u.id", "u.name", "u.email",
                "a.street", "a.city", "a.postalCode")
        .join(Join.LEFT, "userAddress as ua", "u.id = ua.userId")
        .join(Join.LEFT, "addresses as a",    "a.id = ua.addressId")
        .where("u.id = :id", p -> p.put("id", userId));

List<UserWithAddress> result = new Runner<UserWithAddress>(connection)
        .select(selector, rs -> new UserWithAddress(
                rs.getInt("id"),
                rs.getString("name"),
                rs.getString("street"),
                rs.getString("city")
        ));
```

For collections (one user → many orders), fetch them separately and compose in your service layer:

```java
List<UserDao> users = runner.select(userSelector, UserDao.class);
List<OrderDao> orders = runner.select(orderSelector, OrderDao.class);

// compose in your application code
Map<Integer, List<OrderDao>> ordersByUser = orders.stream()
        .collect(Collectors.groupingBy(OrderDao::getUserId));
```

This keeps queries visible, predictable, and easy to optimize.

---

## [Metrics](#table-of-contents)

JOrm includes a built-in performance monitoring system. Enable it per query with `enableMetrics(alias)`:

```java
new Runner<UserDao>(connection)
        .enableMetrics("get_users")
        .select(selector, UserDao.class);
```

Metrics are stored **globally as a singleton** — shared across all `Runner` instances.

### [Slow Query Detection](#table-of-contents)

Configure the global threshold (default: 200ms):

```java
Metrics.setSlowThreshold(300); // queries over 300ms are marked as slow
```

### [Accessing Metrics](#table-of-contents)

```java
// Metrics for a specific alias
Metrics m = JormLogger.getMetrics("get_users");
long avg = m.getAverage();                     // average duration in ms
List<TimeRecord> slow = m.getSlowQueries();    // slow query records

// All slow queries across all aliases
List<TimeRecord> allSlow = JormLogger.getAllSlowQueries();

// Full metrics map
Map<String, Metrics> all = JormLogger.getMetrics();
```

### [Debug Endpoint](#table-of-contents)

`getMetricsSummary()` returns a JSON string ready to be served from a debug endpoint:

```java
// Spring
@GetMapping("/debug/metrics")
public ResponseEntity<String> metrics() {
    return ResponseEntity.ok()
            .contentType(MediaType.APPLICATION_JSON)
            .body(JormLogger.getMetricsSummary());
}
```

Example response:

```json
{
  "slowThresholdMs": 200,
  "queries": {
    "get_users": {
      "avgMs": 12,
      "slowCount": 0,
      "slowQueries": []
    },
    "get_orders": {
      "avgMs": 340,
      "slowCount": 3,
      "slowQueries": [
        { "sql": "SELECT ...", "durationMs": 412 },
        { "sql": "SELECT ...", "durationMs": 387 },
        { "sql": "SELECT ...", "durationMs": 298 }
      ]
    }
  }
}
```

### [Flush](#table-of-contents)

Clear all accumulated metrics (useful between test runs or on demand):

```java
JormLogger.flush();
```

---

## [Debug Logging](#table-of-contents)

Enable query logging for a specific runner:

```java
List<UserDao> users = new Runner<UserDao>(connection)
        .enableLogs()
        .select(selector, UserDao.class);
```

---

## [Caching](#table-of-contents)

`Jorm` can keep the result of a query in a cache, so the same query with the same parameters does not reach the database again. It is opt-in per query: only `cachedSelect` uses it.

```java
Selector selector = new Selector()
        .select("users", "id", "name", "email")
        .where("role = :role", "role", role);

List<UserDao> users = jorm.cachedSelect(selector, UserDao.class);                       // default TTL
List<UserDao> fresh = jorm.cachedSelect(selector, UserDao.class, Duration.ofSeconds(5)); // TTL for this query
List<UserDao> admins = jorm.cachedSelect(UserDao.class, s -> s.where("role = :role", "role", "admin")); // from the entity
```

The first call runs the query (on a [replica](#let-jorm-manage-the-connections-pool-and-read-replicas) when there are any) and stores the rows. The next ones come from the cache until the TTL passes or a write invalidates them.

**The key includes the parameters.** It is built from the query itself: tables, entity type, generated SQL and bound values.

```
users|app.UserDao|SELECT id, name, email FROM users WHERE role = ?|[admin]
```

`role = 'user'`, another `IN (...)` list (or the same one in another order) or another entity type is another entry.

### [Invalidation](#table-of-contents)

Writes made through `Jorm` drop the cached queries of the tables they touched, right after they commit:

```java
jorm.update(update);                       // drops every cached query that read "users"

jorm.inTransaction(tx -> {
    tx.insert(UserDao.class, user);
    tx.insert(OrderDao.class, order);
});                                         // after the commit: drops "users" and "orders"
```

- A transaction that rolls back invalidates nothing. A query with a join is dropped when any of its tables is written.
- Insert, update, delete and batch insert made with `jorm` or `tx` are tracked. Raw SQL on `tx.connection()` or `jorm.connection()`, another application or a migration are not: call `jorm.invalidateCache("users")` for those (or `jorm.clearCache()`).
- With read replicas, a replica that lags can put an old row back in the cache just after an invalidation. Use a short TTL for those queries, or read them with `jorm.primary().select(...)`.

### [Choosing where it lives: `setCache`](#table-of-contents)

With no setup, the first `cachedSelect` creates an internal in-memory cache (60 s TTL, 1000 entries, least recently used evicted first). To change it, pass a callback to `setCache`:

```java
jorm.setCache(cache -> cache.ttl(Duration.ofMinutes(5)).maxEntries(10_000));   // internal cache, tuned
```

To use Redis or Caffeine, register the provider in the same callback. Both libraries are optional: JOrm does not bring them, add the one you use to your project.

```java
// Caffeine: com.github.ben-manes.caffeine:caffeine (2.9.x for Java 8, 3.x for Java 11+)
jorm.setCache(cache -> cache.provider(CaffeineCacheProvider.create(Duration.ofMinutes(5), 10_000)));

// Redis: redis.clients:jedis (4.x). Shared between application instances.
JedisPool pool = new JedisPool("localhost", 6379);
jorm.setCache(cache -> cache.provider(new RedisCacheProvider(pool)));
```

- **Caffeine** expires entries with the policy of the cache you build; `CaffeineCacheProvider(Cache)` takes one you configured yourself.
- **Redis** stores each entry with a TTL and keeps one Redis set per table, which is how a write drops exactly the affected queries. Keys start with `jorm:` (change it in the constructor). Rows are written with Java serialization, so the **entities must implement `Serializable`**; for JSON or another format pass your own `Serializer`.

**Any other cache.** Register three functions instead of a provider:

```java
Map<String, Object> store = new ConcurrentHashMap<>();

jorm.setCache(cache -> cache
        .get(key -> store.get(key))                                   // null when absent
        .put((key, rows, ttlMs, tables) -> store.put(key, rows))      // tables: what the query read
        .invalidate(table -> store.clear())                           // drop what read this table
        .onError(e -> log.warn("cache failed", e)));                  // optional
```

`get`, `put` and `invalidate` are required (`clear` is optional and only used by `clearCache()`), and you cannot mix them with `provider(...)`. Implementing the `CacheProvider` interface is the same thing in one class.

### [Things to know](#table-of-contents)

- **A cache that fails never fails the query.** If Redis is down, the error goes to `onError` (it prints to `System.err` by default) and the query runs on the database.
- The list a hit returns is shared and read-only; treat the entities in it as read-only too.
- The key uses the text of each parameter (`toString`). Numbers, strings, dates and UUIDs are fine; for your own objects, make sure `toString` includes everything that matters.
- Options that are not part of the SQL, such as `Runner.withDeleted(...)`, are not in the key. `cachedSelect` always uses the default.
- Only `select` queries are cached, not paginated ones (`selectPaginated`, `selectCursor`).
- The in-memory cache is per application instance. With several instances, a write on one does not invalidate the others: use Redis or a short TTL.

JOrm's [Metrics](#metrics) can help you identify which queries are worth caching: start with the ones showing high average duration or frequent slow query flags.

---

## [Why JOrm?](#table-of-contents)

JOrm does not try to abstract SQL away. It gives you:

- A **fluent query builder** that composes cleanly
- **Automatic entity mapping** when you want convenience
- **Manual mapping** when you need control
- **Built-in metrics** without any extra dependency
- A **near-zero startup cost** — no reflection scanning, no proxy generation, no context initialization

Because of its **< 160KB footprint** and **single lightweight dependency**, JOrm is especially well-suited for:

- AWS Lambda and other FaaS platforms where cold start time matters
- Microservices that need a small, auditable dependency tree
- High-throughput APIs where ORM overhead is unacceptable

---
## [Testing](#table-of-contents)

JOrm includes integration tests powered by [Testcontainers](https://testcontainers.com/).

The entire test suite lives in a single dialect-agnostic class (`AbstractDialectTest`) and
runs **unchanged against all three supported databases**: PostgreSQL, MySQL and Oracle. Each
dialect (`PostgresTest`, `MysqlTest`, `OracleTest`) simply provides its own connection and
mock schema — the actual test cases (SELECT, pagination, WHERE IN, insert/upsert, batch,
update, soft/hard delete and transactions) are shared.

Running the same assertions across three real database engines makes the library
significantly more robust: any dialect-specific SQL generation issue, mapping mismatch or
transactional edge case surfaces immediately, because the expected behavior is verified
identically on every engine.

Each suite spins up a real database inside a Docker container via Testcontainers, so queries,
mappings, and transactions are validated against an actual database engine — not a mock or an
in-memory substitute. This guarantees that behavior in tests matches real-world environments
without requiring developers to install or configure PostgreSQL, MySQL or Oracle locally.

To keep the suite fast, each dialect starts its container **once** and shares it across all
test methods, rather than booting a fresh container per test.
---
## [Why JOrm Exists](#table-of-contents)

JOrm was created after working on large enterprise systems where SQL queries were duplicated across many services.

Adding a new column often required searching and modifying dozens of queries across the codebase.

Traditional ORMs like Hibernate were not a good fit for those environments due to their complexity and heavy dependencies.

JOrm was designed as a lightweight alternative that allows developers to keep full control over SQL while reducing duplication and improving maintainability.
---

## [License](#table-of-contents)

MIT License
