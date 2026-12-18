package io.github.str4ng3r.connection;

import io.github.str4ng3r.sql.Runner;
import org.junit.Test;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;

import static junit.framework.TestCase.*;

/** Primary/replica routing, transactions and configuration, with fake nodes (no database). */
public class JormClusterTest {

    private static JormConfig emptyConfig() {
        return JormConfig.from(new Properties());
    }

    private static Jorm cluster(FakeNode primary, boolean fallback, long retryMs, FakeNode... replicas) {
        return new Jorm(emptyConfig(), primary, FakeNode.factories(replicas), 2, 200, fallback, retryMs);
    }

    private static String nodeOf(Jorm jorm, boolean read) throws SQLException {
        try (Connection c = read ? jorm.readConnection() : jorm.connection()) {
            return c.toString();
        }
    }

    private static boolean readOnly(Jorm jorm, boolean read) throws SQLException {
        try (Connection c = read ? jorm.readConnection() : jorm.connection()) {
            return c.isReadOnly();
        }
    }

    @Test
    public void readsAlternateBetweenReplicasAndWritesGoToThePrimary() throws Exception {
        Jorm jorm = cluster(new FakeNode(), true, 1000, new FakeNode(), new FakeNode());
        List<String> reads = new ArrayList<>();
        for (int i = 0; i < 4; i++) reads.add(nodeOf(jorm, true));
        assertEquals(java.util.Arrays.asList(
                "PooledConnection[replica 1]", "PooledConnection[replica 2]",
                "PooledConnection[replica 1]", "PooledConnection[replica 2]"), reads);
        assertEquals("PooledConnection[primary]", nodeOf(jorm, false));
        assertEquals("PooledConnection[primary]", jorm.transaction(tx -> tx.connection().toString()));
    }

    @Test
    public void replicaConnectionsAreReadOnlyAndThePrimaryIsNot() throws Exception {
        Jorm jorm = cluster(new FakeNode(), true, 1000, new FakeNode());
        assertTrue(readOnly(jorm, true));
        assertFalse(readOnly(jorm, false));
    }

    @Test
    public void withoutReplicasReadsUseThePrimary() throws Exception {
        Jorm jorm = cluster(new FakeNode(), true, 1000);
        assertEquals("PooledConnection[primary]", nodeOf(jorm, true));
        assertFalse("the primary must stay writable", readOnly(jorm, true));
    }

    @Test
    public void aReplicaThatFailsIsSkippedUntilTheRetryWindowPasses() throws Exception {
        FakeNode broken = new FakeNode();
        FakeNode healthy = new FakeNode();
        broken.down = true;
        Jorm jorm = cluster(new FakeNode(), true, 150, broken, healthy);

        for (int i = 0; i < 6; i++) assertEquals("PooledConnection[replica 2]", nodeOf(jorm, true));
        assertEquals("the broken replica is tried once, then left alone", 1, broken.attempts.get());

        broken.down = false;
        Thread.sleep(200);
        List<String> seen = new ArrayList<>();
        for (int i = 0; i < 4; i++) seen.add(nodeOf(jorm, true));
        assertTrue(seen.toString(), seen.contains("PooledConnection[replica 1]"));
    }

    @Test
    public void whenEveryReplicaIsDownReadsFallBackToThePrimary() throws Exception {
        FakeNode a = new FakeNode();
        FakeNode b = new FakeNode();
        a.down = true;
        b.down = true;
        Jorm jorm = cluster(new FakeNode(), true, 1000, a, b);
        assertEquals("PooledConnection[primary]", nodeOf(jorm, true));
        assertFalse(readOnly(jorm, true));
    }

    @Test
    public void withoutFallbackReadsFailWhenEveryReplicaIsDown() throws Exception {
        FakeNode a = new FakeNode();
        a.down = true;
        Jorm jorm = cluster(new FakeNode(), false, 1000, a);
        try {
            jorm.readConnection();
            fail();
        } catch (io.github.str4ng3r.JormException e) {
            assertEquals("node is down", e.getMessage());
            assertEquals("node is down", e.getSQLException().getMessage());
        }
        a.down = false; // it is retried even inside the retry window, since nothing else is left
        assertEquals("PooledConnection[replica 1]", nodeOf(jorm, true));
    }

    @Test
    public void aBusyReplicaIsNotMarkedDown() throws Exception {
        FakeNode busy = new FakeNode();
        Jorm jorm = new Jorm(emptyConfig(), new FakeNode(), FakeNode.factories(busy), 1, 50, true, 10_000);
        Connection hold = jorm.readConnection(); // takes the only slot of the replica
        assertEquals("falls back while it is busy", "PooledConnection[primary]", nodeOf(jorm, true));
        hold.close();
        assertEquals("and goes back as soon as it is free", "PooledConnection[replica 1]", nodeOf(jorm, true));
    }

    @Test
    public void selectsGoToAReplicaAndWritesAndPrimaryGoToThePrimary() throws Exception {
        FakeNode primary = new FakeNode();
        FakeNode replica = new FakeNode();
        Jorm jorm = cluster(primary, true, 1000, replica);
        io.github.str4ng3r.common.Selector selector = new io.github.str4ng3r.common.Selector().select("users", "id");

        expectFake(() -> jorm.select(selector, rs -> "row"));
        assertEquals(1, replica.statements.get());
        assertEquals(0, primary.statements.get());

        expectFake(() -> jorm.update(new io.github.str4ng3r.common.Update().from("users")
                .setColumnsValuesToUpdate(v -> v.put("name", "x"))
                .where("id = :id", p -> p.put("id", 1))));
        expectFake(() -> jorm.delete(new io.github.str4ng3r.common.Delete().from("users")
                .where("id = :id", p -> p.put("id", 1)), true));
        assertEquals(2, primary.statements.get());

        expectFake(() -> jorm.primary().select(selector, rs -> "row"));
        assertEquals("primary() reads from the primary", 3, primary.statements.get());
        assertEquals(1, replica.statements.get());

        expectFake(() -> jorm.transaction(tx -> tx.select(selector, rs -> "row")));
        assertEquals("transactions use the primary", 4, primary.statements.get());

        assertEquals("connections go back even when the query fails", 0, jorm.primaryInUse());
        assertEquals(0, jorm.replicaInUse(0));
    }

    private interface Call {
        void run() throws Exception;
    }

    private static void expectFake(Call call) throws Exception {
        try {
            call.run();
            fail("the fake node should have refused the statement");
        } catch (io.github.str4ng3r.JormException e) {
            assertTrue(e.getMessage(), e.getMessage().contains("fake node"));
            assertNotNull("the SQLException is kept as the cause", e.getSQLException());
        }
    }

    @Test
    public void transactionCommitsAndGivesTheConnectionBack() throws Exception {
        FakeNode primary = new FakeNode();
        Jorm jorm = cluster(primary, true, 1000);
        String result = jorm.transaction(tx -> {
            assertFalse(tx.connection().getAutoCommit());
            return "done";
        });
        assertEquals("done", result);
        assertEquals(1, primary.only().commits.get());
        assertEquals(0, primary.only().rollbacks.get());
        assertEquals(0, jorm.primaryInUse());
        assertTrue(primary.only().autoCommit);
    }

    @Test
    public void transactionRollsBackAndWrapsNonSqlExceptions() throws Exception {
        FakeNode primary = new FakeNode();
        Jorm jorm = cluster(primary, true, 1000);
        try {
            jorm.inTransaction(tx -> {
                throw new IllegalStateException("boom");
            });
            fail();
        } catch (IllegalStateException e) {
            assertEquals("unchecked exceptions reach the caller unchanged", "boom", e.getMessage());
        }
        assertEquals(0, primary.only().commits.get());
        assertTrue(primary.only().rollbacks.get() >= 1);
        assertEquals(0, jorm.primaryInUse());
    }

    @Test
    public void checkedExceptionsAreWrappedKeepingTheOriginalAsCause() throws Exception {
        FakeNode primary = new FakeNode();
        Jorm jorm = cluster(primary, true, 1000);
        final SQLException original = new SQLException("constraint", "23505");
        try {
            jorm.transaction(tx -> {
                throw original;
            });
            fail();
        } catch (io.github.str4ng3r.JormException e) {
            assertSame(original, e.getCause());
            assertSame(original, e.getSQLException());
            assertEquals("23505", e.getSQLException().getSQLState());
        }
        assertTrue(primary.only().rollbacks.get() >= 1);
        assertEquals(0, jorm.primaryInUse());
    }

    @Test
    public void isolationLevelIsAppliedAndRestored() throws Exception {
        FakeNode primary = new FakeNode();
        Jorm jorm = cluster(primary, true, 1000);
        Integer inside = jorm.transaction(Runner.ISOLATION.SERIALIZABLE,
                tx -> tx.connection().getTransactionIsolation());
        assertEquals(Integer.valueOf(Connection.TRANSACTION_SERIALIZABLE), inside);
        assertEquals(Connection.TRANSACTION_READ_COMMITTED, primary.only().isolation);
    }

    @Test
    public void closeShutsEveryPool() throws Exception {
        FakeNode primary = new FakeNode();
        FakeNode replica = new FakeNode();
        Jorm jorm = cluster(primary, true, 1000, replica);
        nodeOf(jorm, true);
        nodeOf(jorm, false);
        jorm.close();
        assertTrue(primary.only().closed);
        assertTrue(replica.only().closed);
        try {
            jorm.connection();
            fail();
        } catch (io.github.str4ng3r.JormException e) {
            assertTrue(e.getMessage().contains("closed"));
        }
    }

    @Test
    public void configurationIsReadFromProperties() {
        Properties p = new Properties();
        try {
            Jorm.fromConfig(JormConfig.from(p));
            fail();
        } catch (IllegalStateException e) {
            assertTrue(e.getMessage().contains("jorm.datasource.url"));
        }

        p.setProperty("jorm.datasource.url", "jdbc:postgresql://primary/app");
        p.setProperty("jorm.datasource.replicas", "jdbc:postgresql://r1/app, jdbc:postgresql://r2/app");
        p.setProperty("jorm.datasource.pool.max-size", "4");
        Jorm jorm = Jorm.fromConfig(JormConfig.from(p)); // nothing is opened until first use
        jorm.close();

        p.setProperty("jorm.datasource.pool.max-size", "many");
        try {
            Jorm.fromConfig(JormConfig.from(p));
            fail();
        } catch (IllegalStateException e) {
            assertTrue(e.getMessage().contains("jorm.datasource.pool.max-size"));
        }

        p.setProperty("jorm.datasource.pool.max-size", "4");
        p.setProperty("jorm.datasource.driver", "no.such.Driver");
        try {
            Jorm.fromConfig(JormConfig.from(p));
            fail();
        } catch (IllegalStateException e) {
            assertTrue(e.getMessage().contains("no.such.Driver"));
        }
    }
}
