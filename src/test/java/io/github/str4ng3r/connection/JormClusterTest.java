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
        return read ? jorm.read(db -> db.connection().toString()) : jorm.write(db -> db.connection().toString());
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
        assertEquals("PooledConnection[primary]", jorm.transaction(db -> db.connection().toString()));
    }

    @Test
    public void replicaConnectionsAreReadOnlyAndThePrimaryIsNot() throws Exception {
        Jorm jorm = cluster(new FakeNode(), true, 1000, new FakeNode());
        assertTrue(jorm.read(db -> db.connection().isReadOnly()));
        assertFalse(jorm.write(db -> db.connection().isReadOnly()));
    }

    @Test
    public void withoutReplicasReadsUseThePrimary() throws Exception {
        Jorm jorm = cluster(new FakeNode(), true, 1000);
        assertEquals("PooledConnection[primary]", nodeOf(jorm, true));
        assertFalse("the primary must stay writable", jorm.read(db -> db.connection().isReadOnly()));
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
        assertFalse(jorm.read(db -> db.connection().isReadOnly()));
    }

    @Test
    public void withoutFallbackReadsFailWhenEveryReplicaIsDown() throws Exception {
        FakeNode a = new FakeNode();
        a.down = true;
        Jorm jorm = cluster(new FakeNode(), false, 1000, a);
        try {
            jorm.read(db -> "never");
            fail();
        } catch (SQLException e) {
            assertEquals("node is down", e.getMessage());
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
    public void transactionCommitsAndGivesTheConnectionBack() throws Exception {
        FakeNode primary = new FakeNode();
        Jorm jorm = cluster(primary, true, 1000);
        String result = jorm.transaction(db -> {
            assertFalse(db.connection().getAutoCommit());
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
            jorm.inTransaction(db -> {
                throw new IllegalStateException("boom");
            });
            fail();
        } catch (SQLException e) {
            assertEquals("boom", e.getMessage());
            assertTrue(e.getCause() instanceof IllegalStateException);
        }
        assertEquals(0, primary.only().commits.get());
        assertTrue(primary.only().rollbacks.get() >= 1);
        assertEquals(0, jorm.primaryInUse());
    }

    @Test
    public void sqlExceptionsPassThroughUnchanged() throws Exception {
        Jorm jorm = cluster(new FakeNode(), true, 1000);
        final SQLException original = new SQLException("constraint");
        try {
            jorm.write(db -> {
                throw original;
            });
            fail();
        } catch (SQLException e) {
            assertSame(original, e);
        }
        assertEquals(0, jorm.primaryInUse());
    }

    @Test
    public void isolationLevelIsAppliedAndRestored() throws Exception {
        FakeNode primary = new FakeNode();
        Jorm jorm = cluster(primary, true, 1000);
        Integer inside = jorm.transaction(Runner.ISOLATION.SERIALIZABLE,
                db -> db.connection().getTransactionIsolation());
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
            jorm.write(db -> null);
            fail();
        } catch (SQLException e) {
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
