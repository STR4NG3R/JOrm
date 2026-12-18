import common.DeleteTest;
import common.InsertTest;
import common.SelectTest;
import common.UpdateTest;
import dao.UserDao;
import dao.UuidItem;
import dao.UuidItemText;
import io.github.str4ng3r.common.Constants;
import io.github.str4ng3r.common.Order;
import io.github.str4ng3r.common.Selector;
import io.github.str4ng3r.common.Template;
import io.github.str4ng3r.exceptions.InvalidCurrentPageException;
import io.github.str4ng3r.exceptions.InvalidSqlGenerationException;
import io.github.str4ng3r.sql.CursorPage;
import io.github.str4ng3r.sql.Page;
import io.github.str4ng3r.sql.Runner;
import org.junit.FixMethodOrder;
import org.junit.Test;
import org.junit.runners.MethodSorters;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static junit.framework.TestCase.*;

/**
 * Dialect-agnostic integration test suite. Each concrete subclass wires up a
 * database (via Testcontainers), provides its {@link Connection}, its
 * {@link Constants.SqlDialect} and loads its own mock schema. All the actual
 * test cases live here and run against every supported database.
 *
 * @author Pablo Eduardo Martinez Solis
 */
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
public abstract class AbstractDialectTest {

    /** Live JDBC connection to the running container. */
    protected abstract Connection getConnection() throws SQLException;

    /** SQL dialect used to build the queries for this database. */
    protected abstract Constants.SqlDialect dialect();

    /** Connection settings (url, username, password) of the running database, for tests that open their own pool. */
    protected java.util.Properties datasource() {
        throw new UnsupportedOperationException("datasource() is not implemented by " + getClass().getSimpleName());
    }

    /**
     * Connection used by the UUID tests. Defaults to the shared one; PostgreSQL
     * overrides it with a strict connection (no {@code stringtype=unspecified}),
     * which would otherwise hide uuid-vs-varchar parameter type errors.
     */
    protected Connection getStrictConnection() throws SQLException {
        return getConnection();
    }

    // -------------------------------------------------------------------------
    // Helpers
    // -------------------------------------------------------------------------

    protected List<UserDao> getUser(boolean withDeleted, Selector s)
            throws SQLException, InvalidSqlGenerationException {
        return new Runner<UserDao>(getConnection())
                .withDeleted(withDeleted)
                .select(s, UserDao.class);
    }

    // -------------------------------------------------------------------------
    // SELECT
    // -------------------------------------------------------------------------

    @Test
    public void a_selectManualMapping() throws SQLException, InvalidSqlGenerationException {
        List<UserDao> list = new Runner<UserDao>(getConnection())
                .enableMetrics("get_users_manual_map")
                .select(SelectTest.getUserById(dialect(), 4), rs -> {
                    try {
                        return new UserDao(rs.getInt("id"), rs.getString("name"), rs.getString("email"));
                    } catch (SQLException e) {
                        throw new RuntimeException(e);
                    }
                });
        assertFalse("manual mapping should return the user", list.isEmpty());
        assertEquals(Integer.valueOf(4), list.get(0).getId());
    }

    @Test
    public void b_selectAutoMapping() throws SQLException, InvalidSqlGenerationException {
        List<UserDao> list = new Runner<UserDao>(getConnection())
                .select(SelectTest.allUsers(dialect()), UserDao.class);
        assertTrue("auto mapping should return users", list.size() > 0);
    }

    @Test
    public void c_selectPaginated()
            throws SQLException, InvalidCurrentPageException, InvalidSqlGenerationException {
        Template<List<UserDao>> paginated = new Runner<UserDao>(getConnection())
                .selectPaginated(1, 5, SelectTest.allUsers(dialect()), UserDao.class);
        assertNotNull(paginated);
        assertFalse(paginated.getData().isEmpty());
        assertEquals(Integer.valueOf(5), paginated.getPageSize());
        assertEquals("page must contain exactly pageSize rows", 5, paginated.getData().size());

        // page 2 must be a different slice, not the same/unbounded rows
        Template<List<UserDao>> second = new Runner<UserDao>(getConnection())
                .selectPaginated(2, 5, SelectTest.allUsers(dialect()).orderBy("id", false), UserDao.class);
        assertEquals(5, second.getData().size());
        assertFalse(second.getData().get(0).getId().equals(paginated.getData().get(0).getId()));
    }

    // -------------------------------------------------------------------------
    // CURSOR (KEYSET) PAGINATION
    // -------------------------------------------------------------------------

    private Selector usersBy(String col, boolean desc) {
        Order order = desc ? Order.DESC : Order.ASC;
        return SelectTest.allUsers(dialect()).orderBy(col, order).orderBy("id", order);
    }

    private List<Integer> ids(List<UserDao> users) {
        List<Integer> ids = new ArrayList<>();
        for (UserDao u : users) ids.add(u.getId());
        return ids;
    }

    /** Walks every page with the cursor and returns the ids in the order received. */
    private List<Integer> walk(int pageSize, String col, boolean desc, boolean manual)
            throws SQLException, InvalidSqlGenerationException {
        List<Integer> seen = new ArrayList<>();
        String cursor = null;
        for (int guard = 0; guard < 100; guard++) {
            Runner<UserDao> runner = new Runner<UserDao>(getConnection());
            CursorPage<UserDao> page = manual
                    ? runner.selectCursor(pageSize, cursor, usersBy(col, desc),
                            rs -> {
                                try {
                                    return new UserDao(rs.getInt("id"), rs.getString("name"), rs.getString("email"));
                                } catch (SQLException e) {
                                    throw new RuntimeException(e);
                                }
                            })
                    : runner.selectCursor(pageSize, cursor, usersBy(col, desc), UserDao.class);
            assertTrue("a page never exceeds pageSize", page.getData().size() <= pageSize);
            seen.addAll(ids(page.getData()));
            assertEquals(page.getNextCursor() != null, page.hasNext());
            if (!page.hasNext()) return seen;
            assertEquals("a page with a next cursor must be full", pageSize, page.getData().size());
            cursor = page.getNextCursor();
        }
        fail("cursor never ended");
        return seen;
    }

    @Test
    public void c2_cursorWalksEveryRowOnceWithTiebreaker()
            throws SQLException, InvalidSqlGenerationException {
        // role has many duplicates, so the id tiebreaker is what keeps pages stable
        List<Integer> expected = ids(getUser(true, usersBy("role", false)));
        assertTrue(expected.size() > 7);
        assertEquals(expected, walk(4, "role", false, false));
        assertEquals("page size dividing the total evenly", expected, walk(expected.size(), "role", false, false));
    }

    @Test
    public void c3_cursorOverTimestampColumnDescending()
            throws SQLException, InvalidSqlGenerationException {
        List<Integer> expected = ids(getUser(true, usersBy("createdAt", true)));
        assertEquals(expected, walk(6, "createdAt", true, false));
    }

    @Test
    public void c4_cursorWithManualMapping()
            throws SQLException, InvalidSqlGenerationException {
        List<Integer> expected = ids(getUser(true, usersBy("role", true)));
        assertEquals(expected, walk(5, "role", true, true));
    }

    @Test
    public void c4b_bothPaginationStylesShareTheSamePageType()
            throws SQLException, InvalidSqlGenerationException, InvalidCurrentPageException {
        Runner<UserDao> runner = new Runner<UserDao>(getConnection());
        Page<UserDao> offset = runner.selectPaginated(1, 5, usersBy("id", false), UserDao.class);
        Page<UserDao> cursor = runner.selectCursor(5, null, usersBy("id", false), UserDao.class);

        // same rows through the same type
        assertEquals(ids(cursor.getData()), ids(offset.getData()));
        assertEquals(Integer.valueOf(5), offset.getPageSize());
        assertEquals(Integer.valueOf(5), cursor.getPageSize());
        assertTrue(offset.hasNext());
        assertTrue(cursor.hasNext());

        // offset-only metadata
        assertEquals(Integer.valueOf(1), offset.getCurrentPage());
        assertNotNull(offset.getCount());
        assertNotNull(offset.getTotalPages());
        assertNull(offset.getNextCursor());
        // cursor-only metadata
        assertNotNull(cursor.getNextCursor());
        assertNull(cursor.getCurrentPage());
        assertNull(cursor.getCount());
        assertNull(cursor.getTotalPages());

        // offset: last page has no next
        Page<UserDao> last = runner.selectPaginated(offset.getTotalPages(), 5, usersBy("id", false), UserDao.class);
        assertFalse(last.hasNext());
    }

    @Test
    public void c4c_cursorWithCountFillsCountAndTotalPages()
            throws SQLException, InvalidSqlGenerationException {
        Runner<UserDao> runner = new Runner<UserDao>(getConnection());
        int total = getUser(true, usersBy("id", false)).size();

        // not requested -> not computed
        assertNull(runner.selectCursor(5, null, usersBy("id", false), UserDao.class).getCount());

        // chained opt-in on the first page
        Page<UserDao> first = runner.selectCursor(5, null, usersBy("id", false), UserDao.class).withCount();
        assertEquals(Integer.valueOf(total), first.getCount());
        assertEquals(Integer.valueOf((int) Math.ceil(total / 5.0)), first.getTotalPages());
        assertNull(first.getCurrentPage());
        assertEquals(5, first.getData().size());

        // the count ignores the cursor: page 2 reports the same total
        Page<UserDao> second = runner.selectCursor(5, first.getNextCursor(), usersBy("id", false), UserDao.class)
                .withCount();
        assertEquals(Integer.valueOf(total), second.getCount());
        assertEquals(first.getTotalPages(), second.getTotalPages());
        assertFalse(ids(second.getData()).contains(first.getData().get(0).getId()));
    }

    @Test
    public void c4d_cursorCountRespectsFiltersAndManualMapping()
            throws SQLException, InvalidSqlGenerationException {
        Runner<UserDao> runner = new Runner<UserDao>(getConnection());
        int admins = getUser(true, usersBy("id", false).andWhere("role = :role", p -> p.put("role", "admin"))).size();
        assertTrue(admins > 0);

        Page<UserDao> page = runner.selectCursor(1,
                null,
                usersBy("id", false).andWhere("role = :role", p -> p.put("role", "admin")),
                rs -> {
                    try {
                        return new UserDao(rs.getInt("id"), rs.getString("name"), rs.getString("email"));
                    } catch (SQLException e) {
                        throw new RuntimeException(e);
                    }
                }).withCount();
        assertEquals(Integer.valueOf(admins), page.getCount());
        assertEquals(Integer.valueOf(admins), page.getTotalPages()); // pageSize 1
    }

    @Test
    public void c4e_sameSelectorCanBeReusedAcrossPages()
            throws SQLException, InvalidSqlGenerationException {
        Runner<UserDao> runner = new Runner<UserDao>(getConnection());
        int total = getUser(true, usersBy("id", false)).size();
        Selector selector = usersBy("id", false);

        Page<UserDao> first = runner.selectCursor(5, null, selector, UserDao.class).withCount();
        Page<UserDao> second = runner.selectCursor(5, first.getNextCursor(), selector, UserDao.class).withCount();
        assertEquals(Integer.valueOf(total), first.getCount());
        assertEquals("count must not carry the previous cursor", Integer.valueOf(total), second.getCount());
        assertEquals(ids(getUser(true, usersBy("id", false))).subList(5, 10), ids(second.getData()));
    }

    @Test
    public void c5_cursorLastPageHasNoNextCursor() throws SQLException, InvalidSqlGenerationException {
        int total = getUser(true, usersBy("id", false)).size();
        CursorPage<UserDao> all = new Runner<UserDao>(getConnection())
                .selectCursor(total + 10, null, usersBy("id", false), UserDao.class);
        assertEquals(total, all.getData().size());
        assertFalse(all.hasNext());
        assertNull(all.getNextCursor());
    }

    @Test
    public void c6_invalidCursorIsRejected() throws SQLException, InvalidSqlGenerationException {
        try {
            new Runner<UserDao>(getConnection())
                    .selectCursor(5, "not-a-valid-cursor!", usersBy("id", false), UserDao.class);
            fail("expected IllegalArgumentException");
        } catch (IllegalArgumentException expected) {
            assertEquals("Invalid cursor", expected.getMessage());
        }
    }

    @Test
    public void d_selectWhereIn() throws SQLException, InvalidSqlGenerationException {
        List<UserDao> list = getUser(true, SelectTest.usersByIds(dialect(), Arrays.asList(1, 2, 3)));
        assertEquals("WHERE IN should return exactly 3 users", 3, list.size());
    }

    // -------------------------------------------------------------------------
    // INSERT / UPSERT / BATCH
    // -------------------------------------------------------------------------

    @Test
    public void e_insertSetsCreatedAt()
            throws SQLException, InvalidSqlGenerationException, IllegalAccessException {
        new Runner<UserDao>(getConnection())
                .insert(UserDao.class, InsertTest.newUser("InsertOne", "insertone@example.com"));

        List<UserDao> found = getUser(true, SelectTest.userByEmail(dialect(), "insertone@example.com"));
        assertFalse(found.isEmpty());
        assertNotNull("createdAt must be set on insert", found.get(0).getCreatedAt());
    }

    @Test
    public void f_batchInsert()
            throws SQLException, InvalidSqlGenerationException, IllegalAccessException {
        new Runner<UserDao>(getConnection())
                .insert(UserDao.class, InsertTest.userBatch("Batch", 5), 3);

        List<UserDao> found = getUser(true, SelectTest.userByEmail(dialect(), "batch1@example.com"));
        assertFalse("first batch user should exist", found.isEmpty());
        assertEquals("Batch1", found.get(0).getName());
    }

    @Test
    public void g_upsertUpdatesWhenIdPresent()
            throws SQLException, InvalidSqlGenerationException, IllegalAccessException {
        UserDao user = getUser(true, SelectTest.getUserById(dialect(), 5)).get(0);
        user.setName("UpsertUpdated");

        new Runner<UserDao>(getConnection())
                .insert(UserDao.class, user);

        UserDao updated = getUser(true, SelectTest.getUserById(dialect(), 5)).get(0);
        assertEquals("UpsertUpdated", updated.getName());
        assertNotNull("updatedAt must be set on update", updated.getUpdatedAt());
    }

    // -------------------------------------------------------------------------
    // UPDATE
    // -------------------------------------------------------------------------

    @Test
    public void h_updateBuilder() throws SQLException, InvalidSqlGenerationException {
        int affected = new Runner<Void>(getConnection())
                .update(UpdateTest.updateName(dialect(), 1, "UpdatedByBuilder"));
        assertEquals(1, affected);

        UserDao user = getUser(true, SelectTest.getUserById(dialect(), 1)).get(0);
        assertEquals("UpdatedByBuilder", user.getName());
    }

    @Test
    public void i_updateExcludeColumns() throws SQLException, InvalidSqlGenerationException {
        UserDao before = getUser(true, SelectTest.getUserById(dialect(), 2)).get(0);
        String originalPassword = before.getPassword();

        int affected = new Runner<Void>(getConnection())
                .update(UpdateTest.updateExcludingPassword(dialect(), 2, "ExcludedColsUser", "should-not-save"));
        assertEquals(1, affected);

        UserDao after = getUser(true, SelectTest.getUserById(dialect(), 2)).get(0);
        assertEquals("ExcludedColsUser", after.getName());
        assertEquals("password must be unchanged (excluded)", originalPassword, after.getPassword());
    }

    // -------------------------------------------------------------------------
    // DELETE
    // -------------------------------------------------------------------------

    @Test
    public void j_softDeleteByBuilder() throws SQLException, InvalidSqlGenerationException {
        new Runner<Void>(getConnection())
                .delete(DeleteTest.deleteUserById(dialect(), 7), false);

        UserDao user = getUser(true, SelectTest.getUserById(dialect(), 7)).get(0);
        assertNotNull("deletedAt should be set after soft delete", user.getDeletedAt());
        assertTrue("soft-deleted user must be hidden without withDeleted",
                getUser(false, SelectTest.getUserById(dialect(), 7)).isEmpty());
    }

    @Test
    public void k_softDeleteByEntity() throws SQLException, InvalidSqlGenerationException {
        new Runner<UserDao>(getConnection())
                .delete(DeleteTest.userWithId(8), false);

        UserDao user = getUser(true, SelectTest.getUserById(dialect(), 8)).get(0);
        assertNotNull(user.getDeletedAt());
        assertTrue(getUser(false, SelectTest.getUserById(dialect(), 8)).isEmpty());
    }

    @Test
    public void l_hardDeleteByBuilder() throws SQLException, InvalidSqlGenerationException {
        new Runner<Void>(getConnection())
                .delete(DeleteTest.deleteUserById(dialect(), 9), true);
        assertTrue("hard-deleted user must not exist",
                getUser(true, SelectTest.getUserById(dialect(), 9)).isEmpty());
    }

    @Test
    public void m_hardDeleteByEntity() throws SQLException, InvalidSqlGenerationException {
        new Runner<UserDao>(getConnection())
                .delete(DeleteTest.userWithId(10), true);
        assertTrue(getUser(true, SelectTest.getUserById(dialect(), 10)).isEmpty());
    }

    // -------------------------------------------------------------------------
    // TRANSACTIONS
    // -------------------------------------------------------------------------

    @Test
    public void n_transactionCommits() throws Exception {
        new Runner<UserDao>(getConnection()).transaction(runner ->
                runner.insert(UserDao.class, InsertTest.newUser("TxUser", "txuser@example.com")));

        assertFalse(getUser(true, SelectTest.userByEmail(dialect(), "txuser@example.com")).isEmpty());
    }

    @Test
    public void o_transactionRollsBack() throws Exception {
        try {
            new Runner<UserDao>(getConnection()).transaction(runner -> {
                runner.insert(UserDao.class, InsertTest.newUser("Rollback", "rollback@example.com"));
                throw new RuntimeException("boom");
            });
        } catch (SQLException ignored) {
            // expected: wrapped and rethrown after rollback
        }
        assertTrue("rolled-back user must not exist",
                getUser(true, SelectTest.userByEmail(dialect(), "rollback@example.com")).isEmpty());
    }

    @Test
    public void p_transactionCommitsWithIsolationLevel() throws Exception {
        new Runner<UserDao>(getConnection()).transaction(Runner.ISOLATION.READ_COMMITTED, runner ->
                runner.insert(UserDao.class, InsertTest.newUser("TxIsolation", "tx.isolation@example.com")));

        assertFalse("committed user with isolation level must exist",
                getUser(true, SelectTest.userByEmail(dialect(), "tx.isolation@example.com")).isEmpty());
    }

    @Test
    public void q_transactionRollsBackWithIsolationLevel() throws Exception {
        try {
            new Runner<UserDao>(getConnection()).transaction(Runner.ISOLATION.SERIALIZABLE, runner -> {
                runner.insert(UserDao.class, InsertTest.newUser("TxIsoRollback", "tx.iso.rollback@example.com"));
                throw new RuntimeException("boom");
            });
        } catch (SQLException ignored) {
            // expected: wrapped and rethrown after rollback
        }
        assertTrue("rolled-back user (isolation level) must not exist",
                getUser(true, SelectTest.userByEmail(dialect(), "tx.iso.rollback@example.com")).isEmpty());
    }

    @Test
    public void r_manualTransactionCommits() throws Exception {
        Runner<UserDao> runner = new Runner<UserDao>(getConnection());
        runner.beginTransaction();
        try {
            runner.insert(UserDao.class, InsertTest.newUser("ManualCommit", "manual.commit@example.com"));
            runner.commit();
        } catch (Exception e) {
            runner.rollback();
            throw e;
        }
        assertFalse("manually committed user must exist",
                getUser(true, SelectTest.userByEmail(dialect(), "manual.commit@example.com")).isEmpty());
    }

    @Test
    public void s_manualTransactionRollsBack() throws Exception {
        Runner<UserDao> runner = new Runner<UserDao>(getConnection());
        runner.beginTransaction();
        try {
            runner.insert(UserDao.class, InsertTest.newUser("ManualRollback", "manual.rollback@example.com"));
            throw new RuntimeException("boom");
        } catch (Exception e) {
            runner.rollback();
        }
        assertTrue("manually rolled-back user must not exist",
                getUser(true, SelectTest.userByEmail(dialect(), "manual.rollback@example.com")).isEmpty());
    }

    @Test
    public void t_rollbackDiscardsAllOperationsInTransaction() throws Exception {
        try {
            new Runner<UserDao>(getConnection()).transaction(runner -> {
                runner.insert(UserDao.class, InsertTest.newUser("MultiA", "multi.a@example.com"));
                runner.insert(UserDao.class, InsertTest.newUser("MultiB", "multi.b@example.com"));
                throw new RuntimeException("boom after two inserts");
            });
        } catch (SQLException ignored) {
            // expected
        }
        assertTrue("first insert must be rolled back",
                getUser(true, SelectTest.userByEmail(dialect(), "multi.a@example.com")).isEmpty());
        assertTrue("second insert must be rolled back",
                getUser(true, SelectTest.userByEmail(dialect(), "multi.b@example.com")).isEmpty());
    }

    @Test
    public void u_autoCommitRestoredAfterTransaction() throws Exception {
        Connection con = getConnection();
        boolean autoCommitBefore = con.getAutoCommit();

        new Runner<UserDao>(getConnection()).transaction(runner ->
                runner.insert(UserDao.class, InsertTest.newUser("AutoCommitCheck", "autocommit.check@example.com")));

        assertEquals("autoCommit must be restored to its original value after the transaction",
                autoCommitBefore, con.getAutoCommit());

        // A subsequent insert outside any transaction must persist immediately,
        // proving the connection is back in autoCommit mode.
        new Runner<UserDao>(getConnection())
                .insert(UserDao.class, InsertTest.newUser("PostTx", "posttx@example.com"));
        assertFalse("insert after transaction (autoCommit) must persist",
                getUser(true, SelectTest.userByEmail(dialect(), "posttx@example.com")).isEmpty());
    }

    // -------------------------------------------------------------------------
    // CURSOR WITH UUID KEYS
    // -------------------------------------------------------------------------

    private Selector uuidItems(boolean tiesFirst) {
        Selector s = new Selector()
                .select("uuid_items", "id", "name", "createdAt as \"createdAt\"")
                .setDialect(dialect());
        // either createdAt then uuid as tiebreaker, or the uuid alone
        return tiesFirst ? s.orderBy("createdAt", Order.ASC).orderBy("id", Order.ASC) : s.orderBy("id", Order.ASC);
    }

    private <E> List<Object> walkUuid(Class<E> clazz, boolean tiesFirst, int pageSize)
            throws SQLException, InvalidSqlGenerationException {
        List<Object> seen = new ArrayList<>();
        String cursor = null;
        for (int guard = 0; guard < 50; guard++) {
            CursorPage<E> page = new Runner<E>(getStrictConnection())
                    .selectCursor(pageSize, cursor, uuidItems(tiesFirst), clazz);
            for (E e : page.getData())
                seen.add(e instanceof UuidItem ? ((UuidItem) e).getId() : ((UuidItemText) e).getId());
            if (!page.hasNext()) return seen;
            cursor = page.getNextCursor();
        }
        fail("cursor never ended");
        return seen;
    }

    private List<Object> expectedUuidOrder(boolean tiesFirst) throws SQLException, InvalidSqlGenerationException {
        List<Object> ids = new ArrayList<>();
        for (UuidItem i : new Runner<UuidItem>(getStrictConnection()).select(uuidItems(tiesFirst), UuidItem.class))
            ids.add(i.getId());
        return ids;
    }

    @Test
    public void v1_cursorWithUuidTypedIdAsTiebreaker() throws SQLException, InvalidSqlGenerationException {
        List<Object> expected = expectedUuidOrder(true);
        assertEquals(12, expected.size());
        assertEquals(expected, walkUuid(UuidItem.class, true, 5));
        assertEquals(expected, walkUuid(UuidItem.class, true, 1));
    }

    @Test
    public void v2_cursorOrderedByUuidAlone() throws SQLException, InvalidSqlGenerationException {
        List<Object> expected = expectedUuidOrder(false);
        assertEquals(12, expected.size());
        assertEquals(expected, walkUuid(UuidItem.class, false, 4));
    }

    @Test
    public void v3_cursorWithUuidMappedToStringField() throws SQLException, InvalidSqlGenerationException {
        List<Object> expected = new ArrayList<>();
        for (Object id : expectedUuidOrder(true)) expected.add(id.toString());
        assertEquals(expected, walkUuid(UuidItemText.class, true, 5));
    }

    @Test
    public void v4_cursorWithUuidAndManualMapping() throws SQLException, InvalidSqlGenerationException {
        List<Object> expected = new ArrayList<>();
        for (Object id : expectedUuidOrder(true)) expected.add(id.toString());

        List<Object> seen = new ArrayList<>();
        String cursor = null;
        for (int guard = 0; guard < 50; guard++) {
            CursorPage<String> page = new Runner<String>(getStrictConnection())
                    .selectCursor(5, cursor, uuidItems(true), rs -> {
                        try {
                            return rs.getString("id");
                        } catch (SQLException e) {
                            throw new RuntimeException(e);
                        }
                    });
            seen.addAll(page.getData());
            if (!page.hasNext()) break;
            cursor = page.getNextCursor();
        }
        assertEquals(expected, seen);
    }

    // -------------------------------------------------------------------------
    // Migrations
    // -------------------------------------------------------------------------

    /** Compiles a generated migration source file and instantiates it. */
    private static io.github.str4ng3r.migration.Migration compileMigration(java.nio.file.Path file) throws Exception {
        javax.tools.JavaCompiler compiler = javax.tools.ToolProvider.getSystemJavaCompiler();
        java.nio.file.Path out = java.nio.file.Files.createTempDirectory("jorm-mig-classes");
        String libs = new java.io.File(io.github.str4ng3r.migration.Migration.class
                .getProtectionDomain().getCodeSource().getLocation().toURI()).getPath();
        int rc = compiler.run(null, null, null, "-classpath", libs, "-d", out.toString(), file.toString());
        assertEquals("generated migration must compile", 0, rc);
        String className = file.getFileName().toString().replace(".java", "");
        java.net.URLClassLoader loader = new java.net.URLClassLoader(
                new java.net.URL[]{out.toUri().toURL()}, AbstractDialectTest.class.getClassLoader());
        return (io.github.str4ng3r.migration.Migration) loader.loadClass(className).getDeclaredConstructor().newInstance();
    }

    @Test
    public void w1_generateRunAndRevertMigrations() throws Exception {
        Connection c = getConnection();
        java.nio.file.Path dir = java.nio.file.Files.createTempDirectory("jorm-mig");
        io.github.str4ng3r.migration.MigrationRunner runner = new io.github.str4ng3r.migration.MigrationRunner(c);

        // 1. table missing -> CREATE TABLE
        java.nio.file.Path f1 = io.github.str4ng3r.migration.MigrationGenerator
                .generate(c, "CreateMigProducts", dir, null, dao.MigProduct.class);
        assertNotNull(f1);
        io.github.str4ng3r.migration.Migration m1 = compileMigration(f1);
        assertEquals(Arrays.asList(m1.name()), runner.pending(Arrays.asList(m1)));
        assertEquals(Arrays.asList(m1.name()), runner.run(m1));
        assertTrue("running twice does nothing", runner.run(m1).isEmpty());
        assertTrue(io.github.str4ng3r.migration.MigrationGenerator.diff(c, dao.MigProduct.class).isEmpty());
        assertNull("nothing to generate when schema matches",
                io.github.str4ng3r.migration.MigrationGenerator.generate(c, "Noop", dir, null, dao.MigProduct.class));

        try (java.sql.Statement st = c.createStatement()) {
            st.executeUpdate("INSERT INTO mig_products (name) VALUES ('kept')");
        }

        // 2. entity gained a field -> ADD COLUMN only, rows survive
        Thread.sleep(5);
        io.github.str4ng3r.migration.SchemaDiff d2 = io.github.str4ng3r.migration.MigrationGenerator
                .diff(c, dao.MigProductV2.class);
        assertEquals(1, d2.getUp().size());
        assertTrue(d2.getUp().get(0).startsWith("ALTER TABLE mig_products ADD"));
        java.nio.file.Path f2 = io.github.str4ng3r.migration.MigrationGenerator
                .generate(c, "AddPrice", dir, null, dao.MigProductV2.class);
        io.github.str4ng3r.migration.Migration m2 = compileMigration(f2);
        assertEquals(Arrays.asList(m2.name()), runner.run(m1, m2));
        assertEquals(Arrays.asList(m1.name(), m2.name()), runner.applied());
        try (java.sql.Statement st = c.createStatement();
             java.sql.ResultSet rs = st.executeQuery("SELECT name, price FROM mig_products")) {
            assertTrue(rs.next());
            assertEquals("kept", rs.getString(1));
            assertNull(rs.getObject(2));
        }

        // 3. revert one by one
        assertEquals(m2.name(), runner.revert(m1, m2));
        assertFalse(io.github.str4ng3r.migration.MigrationGenerator.diff(c, dao.MigProductV2.class).isEmpty());
        assertEquals(m1.name(), runner.revert(m1, m2));
        assertFalse(io.github.str4ng3r.migration.MigrationGenerator.diff(c, dao.MigProduct.class).isEmpty());
        assertTrue(runner.applied().isEmpty());
        assertNull(runner.revert(m1, m2));
    }

    @Test
    public void w2_failedMigrationIsNotRecordedAndStopsTheRun() throws Exception {
        Connection c = getConnection();
        io.github.str4ng3r.migration.MigrationRunner runner = new io.github.str4ng3r.migration.MigrationRunner(c);
        final boolean[] secondRan = {false};
        io.github.str4ng3r.migration.Migration bad = new io.github.str4ng3r.migration.Migration() {
            public void up(io.github.str4ng3r.migration.MigrationContext ctx) { throw new IllegalStateException("boom"); }
            public void down(io.github.str4ng3r.migration.MigrationContext ctx) { }
            public String name() { return "Bad1800000000001"; }
        };
        io.github.str4ng3r.migration.Migration after = new io.github.str4ng3r.migration.Migration() {
            public void up(io.github.str4ng3r.migration.MigrationContext ctx) { secondRan[0] = true; }
            public void down(io.github.str4ng3r.migration.MigrationContext ctx) { }
            public String name() { return "After1800000000002"; }
        };
        try {
            runner.run(after, bad); // given out of order on purpose
            fail("expected SQLException");
        } catch (SQLException e) {
            assertTrue(e.getMessage().contains("Bad1800000000001"));
        }
        assertFalse(secondRan[0]);
        assertTrue(runner.applied().isEmpty());
        assertTrue(c.getAutoCommit());
    }

    @Test
    public void w3_createWritesAnEmptyCompilableMigration() throws Exception {
        java.nio.file.Path dir = java.nio.file.Files.createTempDirectory("jorm-mig");
        java.nio.file.Path f = io.github.str4ng3r.migration.MigrationGenerator.create("seed data", dir, null);
        assertTrue(f.getFileName().toString().matches("Seeddata\\d{13}\\.java"));
        io.github.str4ng3r.migration.Migration m = compileMigration(f);
        io.github.str4ng3r.migration.MigrationRunner runner = new io.github.str4ng3r.migration.MigrationRunner(getConnection());
        assertEquals(Arrays.asList(m.name()), runner.run(m));
        assertEquals(m.name(), runner.revert(m));
    }

    private List<String> orderSnapshot() throws Exception {
        List<String> out = new ArrayList<>();
        for (dao.MigOrder o : new Runner<dao.MigOrder>(getConnection()).select(
                new Selector().select("mig_orders", "id", "name", "status").orderBy("id", Order.ASC),
                dao.MigOrder.class))
            out.add(o.getId() + "|" + o.getName() + "|" + o.getStatus());
        return out;
    }

    @Test
    public void w4_refactorTableCopyingDeletingAndDroppingColumns() throws Exception {
        Connection c = getConnection();
        io.github.str4ng3r.migration.MigrationRunner runner = new io.github.str4ng3r.migration.MigrationRunner(c);

        // original table, created from its entity
        java.nio.file.Path dir = java.nio.file.Files.createTempDirectory("jorm-mig");
        io.github.str4ng3r.migration.Migration create = compileMigration(
                io.github.str4ng3r.migration.MigrationGenerator.generate(c, "CreateMigOrders", dir, null, dao.MigOrder.class));
        runner.run(create);

        Runner<dao.MigOrder> orders = new Runner<>(c);
        orders.insert(dao.MigOrder.class, new dao.MigOrder("a", "active"));
        orders.insert(dao.MigOrder.class, new dao.MigOrder("b", "inactive"));
        orders.insert(dao.MigOrder.class, new dao.MigOrder("c", "active"));
        orders.insert(dao.MigOrder.class, new dao.MigOrder("d", "inactive"));
        List<String> before = orderSnapshot();
        assertEquals(4, before.size());
        String[] b = before.get(1).split("\\|");
        String[] d = before.get(3).split("\\|");

        io.github.str4ng3r.migration.Migration refactor = new common.ArchiveInactiveOrders1800000000010();
        assertEquals(Arrays.asList(refactor.name()), runner.run(create, refactor));

        // active rows stayed, inactive ones moved with their original ids
        List<String> kept = new ArrayList<>();
        for (dao.MigOrderSlim o : new Runner<dao.MigOrderSlim>(c).select(
                new Selector().select("mig_orders", "id", "name").orderBy("id", Order.ASC), dao.MigOrderSlim.class))
            kept.add(o.getName());
        assertEquals(Arrays.asList("a", "c"), kept);

        List<String> archived = new ArrayList<>();
        for (dao.MigOrderArchive o : new Runner<dao.MigOrderArchive>(c).select(
                new Selector().select("mig_orders_archive", "orderId", "name").orderBy("orderId", Order.ASC),
                dao.MigOrderArchive.class))
            archived.add(o.getOrderId() + "|" + o.getName());
        assertEquals(Arrays.asList(b[0] + "|b", d[0] + "|d"), archived);

        // the column is really gone: the entity that still has it needs it added back
        io.github.str4ng3r.migration.SchemaDiff stillHasStatus =
                io.github.str4ng3r.migration.MigrationGenerator.diff(c, dao.MigOrder.class);
        assertEquals(1, stillHasStatus.getUp().size());
        assertTrue(stillHasStatus.getUp().get(0).contains("status"));
        assertTrue(io.github.str4ng3r.migration.MigrationGenerator.diff(c, dao.MigOrderSlim.class).isEmpty());

        // revert restores the same rows, ids included, and removes the archive
        assertEquals(refactor.name(), runner.revert(create, refactor));
        assertEquals(before, orderSnapshot());
        assertTrue(io.github.str4ng3r.migration.MigrationGenerator.diff(c, dao.MigOrder.class).isEmpty());
        assertTrue(io.github.str4ng3r.migration.MigrationGenerator.diff(c, dao.MigOrderArchive.class)
                .getUp().get(0).startsWith("CREATE TABLE"));

        assertEquals(create.name(), runner.revert(create, refactor)); // cleanup
        assertTrue(runner.applied().isEmpty());
    }

    @Test
    public void w5_commandLineAndRunOnStartupDriveTheConfiguredPackage() throws Exception {
        Connection c = getConnection();
        java.nio.file.Path dir = java.nio.file.Files.createTempDirectory("jorm-cli");
        java.util.Properties p = new java.util.Properties();
        p.setProperty("jorm.migrations.package", "testmigrations");
        p.setProperty("jorm.migrations.directory", dir.toString());
        p.setProperty("jorm.entities", "dao.MigProduct");
        io.github.str4ng3r.migration.MigrationConfig off = io.github.str4ng3r.migration.MigrationConfig.from(p);
        p.setProperty("jorm.migrations.run-on-startup", "true");
        io.github.str4ng3r.migration.MigrationConfig on = io.github.str4ng3r.migration.MigrationConfig.from(p);

        // run-on-startup=false: the application boot does nothing
        assertTrue(io.github.str4ng3r.migration.Migrations.runOnStartup(off, c).isEmpty());
        assertEquals("[ ] CreateMigThings1800000000100\n", cli(off, c, "show").out);

        // ...but the command still runs them
        assertEquals("Executed CreateMigThings1800000000100\n", cli(off, c, "run").out);
        assertEquals("[X] CreateMigThings1800000000100\n", cli(off, c, "show").out);
        assertEquals("No migrations are pending\n", cli(off, c, "run").out);

        // run-on-startup=true: boot applies what is pending, and nothing when up to date
        assertEquals("Reverted CreateMigThings1800000000100\n", cli(off, c, "revert").out);
        assertEquals(Arrays.asList("CreateMigThings1800000000100"),
                io.github.str4ng3r.migration.Migrations.runOnStartup(on, c));
        assertTrue(io.github.str4ng3r.migration.Migrations.runOnStartup(on, c).isEmpty());
        assertEquals("Reverted CreateMigThings1800000000100\n", cli(off, c, "revert").out);
        assertEquals("No migrations to revert\n", cli(off, c, "revert").out);

        // create / generate write into the configured directory
        Cli created = cli(off, c, "create", "Seed");
        assertEquals(0, created.code);
        Cli generated = cli(off, c, "generate", "CreateProducts");
        assertEquals(0, generated.code);
        List<String> files = new ArrayList<>();
        try (java.util.stream.Stream<java.nio.file.Path> s = java.nio.file.Files.list(dir)) {
            s.forEach(f -> files.add(f.getFileName().toString()));
        }
        assertEquals(2, files.size());
        for (String f : files)
            if (f.startsWith("CreateProducts"))
                assertTrue(new String(java.nio.file.Files.readAllBytes(dir.resolve(f)), "UTF-8")
                        .contains("CREATE TABLE mig_products"));

        // errors: exit code 1
        assertEquals(1, cli(off, c, "nonsense").code);
        assertEquals(1, cli(off, c, "create").code);
        assertTrue(cli(off, c).out.startsWith("Usage"));
    }

    private static class Cli {
        int code;
        String out;
    }

    private static Cli cli(io.github.str4ng3r.migration.MigrationConfig config, Connection c, String... args) {
        java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
        java.io.PrintStream ps = new java.io.PrintStream(bytes);
        Cli r = new Cli();
        r.code = io.github.str4ng3r.migration.MigrationCli.execute(config, c, args, ps);
        ps.flush();
        r.out = bytes.toString().replace("\r\n", "\n");
        return r;
    }

    @Test
    public void w6_jormManagesThePoolReplicasAndTransactions() throws Exception {
        java.util.Properties p = datasource();
        String url = p.getProperty("jorm.datasource.url");
        p.setProperty("jorm.datasource.replicas", url + "," + url); // two read nodes (here: the same database)
        p.setProperty("jorm.datasource.pool.max-size", "2");
        p.setProperty("jorm.migrations.package", "testmigrations");
        p.setProperty("jorm.migrations.run-on-startup", "true");

        try (io.github.str4ng3r.connection.Jorm jorm = io.github.str4ng3r.connection.Jorm
                .fromConfig(io.github.str4ng3r.connection.JormConfig.from(p))) {

            // committed transaction
            jorm.inTransaction(tx -> tx.insert(UserDao.class, InsertTest.newUser("Pool", "pool-committed@example.com")));

            // rolled back transaction
            try {
                jorm.inTransaction(tx -> {
                    tx.insert(UserDao.class, InsertTest.newUser("Pool", "pool-rolledback@example.com"));
                    throw new IllegalStateException("boom");
                });
                fail("expected the exception to propagate");
            } catch (IllegalStateException e) {
                assertEquals("boom", e.getMessage());
            }

            assertEquals(1, jorm.select(SelectTest.userByEmail(dialect(), "pool-committed@example.com"), UserDao.class).size());
            assertEquals(0, jorm.select(SelectTest.userByEmail(dialect(), "pool-rolledback@example.com"), UserDao.class).size());
            assertEquals(1, jorm.primary().select(
                    SelectTest.userByEmail(dialect(), "pool-committed@example.com"), UserDao.class).size());

            // reads are read-only, the primary is not, and a returned connection is clean
            try (Connection read = jorm.readConnection()) {
                assertTrue(read.isReadOnly());
            }
            try (Connection primary = jorm.connection()) {
                assertFalse(primary.isReadOnly());
                assertTrue(primary.getAutoCommit());
            }

            // the cursor count takes its own connection: the one of the page is already back in the pool
            CursorPage<UserDao> page = jorm.selectCursor(2, null, usersBy("id", false), UserDao.class);
            assertEquals(2, page.getData().size());
            assertTrue(page.withCount().getCount() >= 2);

            // more threads than connections: everyone gets served, nobody sees an error
            final List<Throwable> errors = new java.util.concurrent.CopyOnWriteArrayList<>();
            List<Thread> threads = new ArrayList<>();
            for (int t = 0; t < 6; t++) {
                final int n = t;
                Thread thread = new Thread(() -> {
                    try {
                        for (int i = 0; i < 5; i++) {
                            jorm.select(SelectTest.userByEmail(dialect(), "pool-committed@example.com"), UserDao.class);
                            jorm.inTransaction(tx -> tx.select(SelectTest.getUserById(dialect(), 1), UserDao.class));
                        }
                    } catch (Throwable e) {
                        errors.add(e);
                    }
                });
                threads.add(thread);
                thread.start();
            }
            for (Thread thread : threads) thread.join();
            assertTrue(errors.toString(), errors.isEmpty());

            // migrations through the same pool
            assertEquals(Arrays.asList("CreateMigThings1800000000100"),
                    io.github.str4ng3r.migration.Migrations.runOnStartup(jorm));
            try (Connection c = jorm.connection()) {
                assertEquals("CreateMigThings1800000000100", new io.github.str4ng3r.migration.MigrationRunner(c)
                        .revert(io.github.str4ng3r.migration.MigrationLoader.fromPackage("testmigrations")));
            }
        }
    }

    // -------------------------------------------------------------------------
    // Transaction example: read, compute in Java, save a summary, remove from the pool
    // -------------------------------------------------------------------------

    /** The same steps as the README example. Returns the average of the batch. */
    private static double processBatch(io.github.str4ng3r.connection.Jorm jorm, String batch) {
        return jorm.transaction(tx -> {
            // 1. read the amounts of the batch
            List<dao.SaleDao> sales = tx.select(
                    new Selector().select("sale_amounts", "amount").where("batch = :batch", p -> p.put("batch", batch)),
                    dao.SaleDao.class);
            if (sales.isEmpty()) throw new IllegalStateException("Batch " + batch + " has no sales");

            // 2. calculate in Java
            double sum = 0;
            for (dao.SaleDao sale : sales) sum += sale.getAmount();
            double average = sum / sales.size();

            // 3. save the summary
            tx.insert(dao.SalesSummaryDao.class,
                    new dao.SalesSummaryDao(batch, average, sales.size()));

            // 4. take the batch out of the pool
            int removed = tx.hardDelete(new io.github.str4ng3r.common.Delete().from("sales_pool").where("batch = :batch", "batch", batch));
            if (removed != 1) throw new IllegalStateException("Batch " + batch + " was not in the pool");

            return average;
        });
    }

    /** The same code as the README example: one payload built from three queries. */
    private static dao.BatchReport report(io.github.str4ng3r.connection.Jorm jorm, String batch) {
        dao.SalesSummaryDao summary = jorm.selectOne(dao.SalesSummaryDao.class, s -> s.where("batch = :batch", "batch", batch))
                .orElse(null);

        List<dao.SaleDao> sales = jorm.select(dao.SaleDao.class, s -> s.where("batch = :batch", "batch", batch));

        int waiting = jorm.select(dao.SalesPoolDao.class).size();

        return new dao.BatchReport(batch, summary, sales, waiting);
    }

    @Test
    public void w7_transactionWithSeveralStepsCommitsOrRollsBackTogether() throws Exception {
        Connection c = getConnection();
        // only what this test creates is dropped afterwards
        List<String> created = Arrays.asList("sale_amounts", "sales_summary", "sales_pool");
        for (Class<?> entity : new Class<?>[]{dao.SaleDao.class, dao.SalesSummaryDao.class, dao.SalesPoolDao.class}) {
            io.github.str4ng3r.migration.SchemaDiff diff = io.github.str4ng3r.migration.MigrationGenerator.diff(c, entity);
            assertEquals("the test table must not exist yet: " + entity.getSimpleName(), 1, diff.getUp().size());
            assertTrue(diff.getUp().get(0).startsWith("CREATE TABLE"));
            try (java.sql.Statement st = c.createStatement()) {
                st.execute(diff.getUp().get(0));
            }
        }

        try (io.github.str4ng3r.connection.Jorm jorm = io.github.str4ng3r.connection.Jorm
                .fromConfig(io.github.str4ng3r.connection.JormConfig.from(datasource()))) {

            jorm.inTransaction(tx -> {
                for (double amount : new double[]{10, 20, 30})
                    tx.insert(dao.SaleDao.class, new dao.SaleDao("OK", amount));
                tx.insert(dao.SaleDao.class, new dao.SaleDao("BROKEN", 50.0));
                tx.insert(dao.SalesPoolDao.class, new dao.SalesPoolDao("OK"));
                // "BROKEN" has sales but is not in the pool: the last step of processBatch fails
            });

            // success: summary saved and batch removed from the pool
            assertEquals(20.0, processBatch(jorm, "OK"), 0.0001);
            List<dao.SalesSummaryDao> ok = jorm.select(
                    new Selector().select("sales_summary", "batch", "average", "salesCount")
                            .where("batch = :b", p -> p.put("b", "OK")), dao.SalesSummaryDao.class);
            assertEquals(1, ok.size());
            assertEquals(20.0, ok.get(0).getAverage(), 0.0001);
            assertEquals(Integer.valueOf(3), ok.get(0).getSalesCount());
            assertEquals(0, jorm.select(new Selector().select("sales_pool", "batch"), dao.SalesPoolDao.class).size());

            // failure at the last step: the summary inserted before it is rolled back too
            try {
                processBatch(jorm, "BROKEN");
                fail("expected the transaction to fail");
            } catch (IllegalStateException e) {
                assertTrue(e.getMessage().contains("was not in the pool"));
            }
            assertEquals(0, jorm.select(
                    new Selector().select("sales_summary", "batch", "average", "salesCount")
                            .where("batch = :b", p -> p.put("b", "BROKEN")), dao.SalesSummaryDao.class).size());

            // a payload built from several queries
            dao.BatchReport done = report(jorm, "OK");
            assertEquals("OK", done.getBatch());
            assertEquals(20.0, done.getSummary().getAverage(), 0.0001);
            assertEquals(3, done.getSales().size());
            assertEquals(0, done.getBatchesWaiting());

            dao.BatchReport failed = report(jorm, "BROKEN");
            assertNull("the failed transaction left no summary", failed.getSummary());
            assertEquals(1, failed.getSales().size());

            // inside a transaction the payload also sees what the same transaction just wrote
            // the README example uses REPEATABLE_READ, which Oracle does not offer
            Runner.ISOLATION isolation = dialect() == Constants.SqlDialect.Oracle
                    ? Runner.ISOLATION.SERIALIZABLE : Runner.ISOLATION.REPEATABLE_READ;
            dao.BatchReport inside = jorm.transaction(isolation, tx -> {
                tx.insert(dao.SalesPoolDao.class, new dao.SalesPoolDao("NEXT"));
                int waiting = tx.select(dao.SalesPoolDao.class).size();
                return new dao.BatchReport("NEXT", null, new ArrayList<dao.SaleDao>(), waiting);
            });
            assertEquals(1, inside.getBatchesWaiting());
        } finally {
            for (String table : created)
                try (java.sql.Statement st = c.createStatement()) {
                    st.execute("DROP TABLE " + table);
                }
        }
    }

    // -------------------------------------------------------------------------
    // Query cache through Jorm
    // -------------------------------------------------------------------------

    private static String cachedName(io.github.str4ng3r.connection.Jorm jorm, String email, Selector selector)
            throws SQLException {
        List<UserDao> rows = jorm.cachedSelect(selector, UserDao.class);
        return rows.isEmpty() ? null : rows.get(0).getName();
    }

    private void rawUpdate(String sql) throws SQLException {
        try (java.sql.Statement st = getConnection().createStatement()) {
            st.executeUpdate(sql);
        }
    }

    @Test
    public void w8_cachedSelectIsInvalidatedByCommittedWritesOnly() throws Exception {
        final String email = "cache-test@example.com";
        try (io.github.str4ng3r.connection.Jorm jorm = io.github.str4ng3r.connection.Jorm
                .fromConfig(io.github.str4ng3r.connection.JormConfig.from(datasource()))) {

            jorm.insert(UserDao.class, InsertTest.newUser("Original", email));
            assertEquals("Original", cachedName(jorm, email, SelectTest.userByEmail(dialect(), email)));

            // changed behind JOrm's back: the cache keeps serving the old row
            rawUpdate("UPDATE users SET name = 'Raw' WHERE email = '" + email + "'");
            assertEquals("Original", cachedName(jorm, email, SelectTest.userByEmail(dialect(), email)));

            // a write through Jorm drops the cached queries of "users"
            jorm.update(new io.github.str4ng3r.common.Update().from("users")
                    .setColumnsValuesToUpdate(v -> v.put("role", "changed"))
                    .where("email = :e", p -> p.put("e", email)));
            assertEquals("Raw", cachedName(jorm, email, SelectTest.userByEmail(dialect(), email)));

            // a rolled back transaction invalidates nothing
            rawUpdate("UPDATE users SET name = 'Raw2' WHERE email = '" + email + "'");
            try {
                jorm.inTransaction(tx -> {
                    tx.update(new io.github.str4ng3r.common.Update().from("users")
                            .setColumnsValuesToUpdate(v -> v.put("role", "never"))
                            .where("email = :e", p -> p.put("e", email)));
                    throw new IllegalStateException("boom");
                });
                fail();
            } catch (IllegalStateException expected) {
            }
            assertEquals("Raw", cachedName(jorm, email, SelectTest.userByEmail(dialect(), email)));

            // a committed transaction does
            jorm.inTransaction(tx -> tx.update(new io.github.str4ng3r.common.Update().from("users")
                    .setColumnsValuesToUpdate(v -> v.put("role", "committed"))
                    .where("email = :e", p -> p.put("e", email))));
            assertEquals("Raw2", cachedName(jorm, email, SelectTest.userByEmail(dialect(), email)));

            // changes made another way are invalidated by hand
            rawUpdate("UPDATE users SET name = 'Raw3' WHERE email = '" + email + "'");
            assertEquals("Raw2", cachedName(jorm, email, SelectTest.userByEmail(dialect(), email)));
            jorm.invalidateCache("users");
            assertEquals("Raw3", cachedName(jorm, email, SelectTest.userByEmail(dialect(), email)));

            // other parameters are other entries
            assertNull(cachedName(jorm, "nobody@example.com", SelectTest.userByEmail(dialect(), "nobody@example.com")));
            assertEquals("Raw3", cachedName(jorm, email, SelectTest.userByEmail(dialect(), email)));
        }
    }

    @Test
    public void w9_aCustomProviderRegisteredInTheCallbackIsUsed() throws Exception {
        final String email = "cache-custom@example.com";
        final java.util.Map<String, Object> store = new java.util.concurrent.ConcurrentHashMap<>();
        final List<String> invalidated = new java.util.concurrent.CopyOnWriteArrayList<>();
        final List<Object> tables = new java.util.concurrent.CopyOnWriteArrayList<>();

        try (io.github.str4ng3r.connection.Jorm jorm = io.github.str4ng3r.connection.Jorm
                .fromConfig(io.github.str4ng3r.connection.JormConfig.from(datasource()))) {
            jorm.setCache(cache -> cache
                    .get(store::get)
                    .put((key, value, ttlMs, readTables) -> {
                        store.put(key, value);
                        tables.addAll(readTables);
                    })
                    .invalidate(table -> {
                        invalidated.add(table);
                        store.clear();
                    }));

            jorm.insert(UserDao.class, InsertTest.newUser("Custom", email));
            assertEquals("Custom", cachedName(jorm, email, SelectTest.userByEmail(dialect(), email)));
            assertEquals(1, store.size());
            assertEquals(Arrays.asList("users"), tables);
            invalidated.clear(); // the insert above already invalidated "users" once

            jorm.update(new io.github.str4ng3r.common.Update().from("users")
                    .setColumnsValuesToUpdate(v -> v.put("role", "x"))
                    .where("email = :e", p -> p.put("e", email)));
            assertEquals("the write told the provider which table changed", Arrays.asList("users"), invalidated);
            assertTrue(store.isEmpty());
        }
    }

    // -------------------------------------------------------------------------
    // Less verbose API (1.6.0)
    // -------------------------------------------------------------------------

    /** A mapper that calls ResultSet methods directly: no try/catch needed. */
    private static final io.github.str4ng3r.sql.RowMapper<UserDao> USER_MAPPER =
            rs -> new UserDao(rs.getInt("id"), rs.getString("name"), rs.getString("role"), rs.getString("email"));

    private io.github.str4ng3r.connection.Jorm jorm() {
        return io.github.str4ng3r.connection.Jorm.fromConfig(io.github.str4ng3r.connection.JormConfig.from(datasource()));
    }

    @Test
    public void x1_rowMapperNeedsNoTryCatch() throws Exception {
        Selector byId = SelectTest.getUserById(dialect(), 1);
        List<UserDao> viaRunner = new Runner<UserDao>(getConnection())
                .select(byId, rs -> new UserDao(rs.getInt("id"), rs.getString("name"), rs.getString("role"), rs.getString("email")));
        assertEquals(1, viaRunner.size());
        assertEquals(Integer.valueOf(1), viaRunner.get(0).getId());

        try (io.github.str4ng3r.connection.Jorm jorm = jorm()) {
            List<UserDao> viaJorm = jorm.select(SelectTest.getUserById(dialect(), 1), USER_MAPPER);
            assertEquals(viaRunner.get(0).getEmail(), viaJorm.get(0).getEmail());

            Page<UserDao> page = jorm.selectPaginated(1, 3, SelectTest.allUsers(dialect()).orderBy("id", Order.ASC), USER_MAPPER);
            assertEquals(3, page.getData().size());

            CursorPage<UserDao> cursor = jorm.selectCursor(2, null, usersBy("id", false), USER_MAPPER);
            assertEquals(2, cursor.getData().size());
            assertTrue(cursor.hasNext());

            // a Function written before RowMapper existed still works
            java.util.function.Function<java.sql.ResultSet, UserDao> old = rs -> {
                try {
                    return new UserDao(rs.getInt("id"), rs.getString("name"), rs.getString("role"), rs.getString("email"));
                } catch (SQLException e) {
                    throw new RuntimeException(e);
                }
            };
            assertEquals(viaRunner.get(0).getEmail(), jorm.select(SelectTest.getUserById(dialect(), 1), old).get(0).getEmail());
        }
    }

    @Test
    public void x2_selectOneAndFindById() throws Exception {
        try (io.github.str4ng3r.connection.Jorm jorm = jorm()) {
            java.util.Optional<UserDao> one = jorm.findById(UserDao.class, 1);
            assertTrue(one.isPresent());
            assertEquals(Integer.valueOf(1), one.get().getId());
            assertNotNull("timestamps are mapped without aliases", one.get().getCreatedAt());

            assertFalse(jorm.findById(UserDao.class, -1).isPresent());

            String email = one.get().getEmail();
            assertEquals(Integer.valueOf(1), jorm.selectOne(UserDao.class, s -> s.where("email = :e", "e", email)).get().getId());
            assertEquals(Integer.valueOf(1), jorm.selectOne(SelectTest.userByEmail(dialect(), email), UserDao.class).get().getId());
            assertEquals(email, jorm.selectOne(SelectTest.getUserById(dialect(), 1), USER_MAPPER).get().getEmail());

            try {
                jorm.selectOne(UserDao.class, null); // the whole table
                fail("more than one row must fail");
            } catch (io.github.str4ng3r.JormException e) {
                assertTrue(e.getMessage(), e.getMessage().contains("at most one row"));
            }
        }
        // the same on Runner, with its checked exceptions
        Runner<UserDao> runner = new Runner<>(getConnection());
        assertEquals(Integer.valueOf(2), runner.findById(UserDao.class, 2).get().getId());
        try {
            runner.selectOne(UserDao.class, null);
            fail();
        } catch (SQLException e) {
            assertTrue(e.getMessage().contains("at most one row"));
        }
    }

    @Test
    public void x3_selectsBuiltFromTheEntity() throws Exception {
        assertEquals("SELECT id, name, email, role, password, createdAt, updatedAt, deletedAt FROM users",
                io.github.str4ng3r.sql.EntitySelector.of(UserDao.class).getSqlAndParameters().getSql().trim()
                        .replaceAll("\\s+", " "));

        try (io.github.str4ng3r.connection.Jorm jorm = jorm()) {
            int total = jorm.select(SelectTest.allUsers(dialect()), UserDao.class).size();
            assertEquals(total, jorm.select(UserDao.class).size());

            List<UserDao> first = jorm.select(UserDao.class, s -> s.where("id = :id", "id", 1));
            assertEquals(1, first.size());
            assertNotNull(first.get(0).getName());

            // pagination needs the dialect: detected from the connection
            Page<UserDao> page = jorm.selectPaginated(2, 3, UserDao.class, s -> s.orderBy("id", Order.ASC));
            assertEquals(3, page.getData().size());
            assertEquals(Integer.valueOf(total), page.getCount());
            List<UserDao> all = jorm.select(UserDao.class, s -> s.orderBy("id", Order.ASC));
            assertEquals(all.get(3).getId(), page.getData().get(0).getId());

            // cursor pagination walks every row exactly once
            List<Integer> walked = new ArrayList<>();
            String cursor = null;
            for (int guard = 0; guard < 100; guard++) {
                CursorPage<UserDao> p = jorm.selectCursor(4, cursor, UserDao.class, s -> s.orderBy("id", Order.ASC));
                for (UserDao u : p.getData()) walked.add(u.getId());
                if (!p.hasNext()) break;
                cursor = p.getNextCursor();
            }
            assertEquals(total, walked.size());
            assertEquals(total, new java.util.HashSet<>(walked).size());

            // cached select built from the entity
            assertEquals(1, jorm.cachedSelect(UserDao.class, s -> s.where("id = :id", "id", 1)).size());
        }

        // and on Runner
        assertEquals(1, new Runner<UserDao>(getConnection()).select(UserDao.class, s -> s.where("id = :id", "id", 1)).size());
    }

    @Test
    public void x4_deleteIsSoftAndHardDeleteIsReal() throws Exception {
        try (io.github.str4ng3r.connection.Jorm jorm = jorm()) {
            jorm.insert(UserDao.class, InsertTest.newUser("Soft", "x4-soft@example.com"));
            jorm.insert(UserDao.class, InsertTest.newUser("Hard", "x4-hard@example.com"));
            jorm.insert(UserDao.class, InsertTest.newUser("SoftEntity", "x4-soft-entity@example.com"));
            jorm.insert(UserDao.class, InsertTest.newUser("HardEntity", "x4-hard-entity@example.com"));

            // builder: soft by default because UserDao has @DeletedAt
            assertEquals(1, jorm.delete(new io.github.str4ng3r.common.Delete().from("users").where("email = :e", "e", "x4-soft@example.com")));
            assertFalse("soft-deleted rows are excluded by default",
                    jorm.selectOne(UserDao.class, s -> s.where("email = :e", "e", "x4-soft@example.com")).isPresent());
            UserDao soft = withDeleted().selectOne(UserDao.class, s -> s.where("email = :e", "e", "x4-soft@example.com")).get();
            assertNotNull("the row stays, stamped", soft.getDeletedAt());

            assertEquals(1, jorm.hardDelete(new io.github.str4ng3r.common.Delete().from("users").where("email = :e", "e", "x4-hard@example.com")));
            assertFalse(jorm.selectOne(UserDao.class, s -> s.where("email = :e", "e", "x4-hard@example.com")).isPresent());

            // entity
            UserDao softEntity = jorm.selectOne(UserDao.class, s -> s.where("email = :e", "e", "x4-soft-entity@example.com")).get();
            assertEquals(1, jorm.delete(softEntity));
            assertFalse(jorm.findById(UserDao.class, softEntity.getId()).isPresent());
            assertNotNull(withDeleted().findById(UserDao.class, softEntity.getId()).get().getDeletedAt());

            UserDao hardEntity = jorm.selectOne(UserDao.class, s -> s.where("email = :e", "e", "x4-hard-entity@example.com")).get();
            assertEquals(1, jorm.hardDelete(hardEntity));
            assertFalse(withDeleted().findById(UserDao.class, hardEntity.getId()).isPresent());

            // inside a transaction too
            jorm.insert(UserDao.class, InsertTest.newUser("Tx", "x4-tx@example.com"));
            int removed = jorm.transaction(tx -> tx.hardDelete(
                    new io.github.str4ng3r.common.Delete().from("users").where("email = :e", "e", "x4-tx@example.com")));
            assertEquals(1, removed);
        }
    }

    /** A runner that also sees soft-deleted rows. */
    private Runner<UserDao> withDeleted() throws SQLException {
        return new Runner<UserDao>(getConnection()).withDeleted(true);
    }

    @Test
    public void x7_transactionRestoresTheIsolationLevel() throws Exception {
        Connection c = getConnection();
        int before = c.getTransactionIsolation();
        new Runner<UserDao>(c).transaction(Runner.ISOLATION.SERIALIZABLE, r -> r.select(UserDao.class));
        assertEquals(before, c.getTransactionIsolation());
        try {
            new Runner<UserDao>(c).transaction(Runner.ISOLATION.SERIALIZABLE, r -> {
                throw new IllegalStateException("boom");
            });
            fail();
        } catch (SQLException expected) {
        }
        assertEquals("restored after a rollback too", before, c.getTransactionIsolation());
    }

    @Test
    public void x6_softDeletedRowsAreExcludedByDefault() throws Exception {
        Runner<UserDao> runner = new Runner<>(getConnection());
        runner.insert(UserDao.class, InsertTest.newUser("Gone", "x6-gone@example.com"));
        UserDao gone = runner.selectOne(UserDao.class, s -> s.where("email = :e", "e", "x6-gone@example.com")).get();
        int visible = runner.select(UserDao.class).size();
        int all = withDeleted().select(UserDao.class).size();

        runner.delete(gone);

        assertEquals(visible - 1, new Runner<UserDao>(getConnection()).select(UserDao.class).size());
        assertEquals("withDeleted(true) still sees it", all, withDeleted().select(UserDao.class).size());
        assertFalse(new Runner<UserDao>(getConnection()).findById(UserDao.class, gone.getId()).isPresent());
        assertEquals(visible - 1, new Runner<UserDao>(getConnection())
                .selectPaginated(1, 1000, UserDao.class, s -> s.orderBy("id", Order.ASC)).getData().size());

        // upsert of a soft-deleted entity updates that row instead of inserting a second one
        UserDao again = new UserDao(gone.getId(), "Renamed", "user", "x6-gone@example.com");
        new Runner<UserDao>(getConnection()).insert(UserDao.class, again);
        assertEquals("no new row", all, withDeleted().select(UserDao.class).size());
        assertEquals("Renamed", withDeleted().findById(UserDao.class, gone.getId()).get().getName());
    }

    /** No throws clause: every Jorm method is unchecked. */
    private static int countUsers(io.github.str4ng3r.connection.Jorm jorm) {
        return jorm.select(UserDao.class).size();
    }

    @Test
    public void x5_jormErrorsAreUncheckedAndKeepTheSqlException() throws Exception {
        try (io.github.str4ng3r.connection.Jorm jorm = jorm()) {
            assertTrue(countUsers(jorm) > 0);
            try {
                jorm.select(new Selector().select("no_such_table", "id"), UserDao.class);
                fail();
            } catch (io.github.str4ng3r.JormException e) {
                assertNotNull("the database error is the cause", e.getSQLException());
            }
            try {
                jorm.insert(UserDao.class, InsertTest.newUser("Dup", SelectTest.class.getSimpleName() + "-dup@example.com"));
                jorm.insert(UserDao.class, InsertTest.newUser("Dup", SelectTest.class.getSimpleName() + "-dup@example.com"));
                fail("email is UNIQUE");
            } catch (io.github.str4ng3r.JormException e) {
                assertNotNull(e.getSQLException().getSQLState());
            }
        }
    }
}
