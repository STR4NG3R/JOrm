package io.github.str4ng3r.connection;

import org.junit.Test;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;

import static junit.framework.TestCase.*;

public class ConnectionPoolTest {

    private static ConnectionPool pool(FakeNode node, int max, long timeoutMs) {
        return new ConnectionPool("test", node, max, timeoutMs);
    }

    @Test
    public void reusesAReturnedConnection() throws Exception {
        FakeNode node = new FakeNode();
        ConnectionPool pool = pool(node, 2, 200);
        pool.acquire().close();
        pool.acquire().close();
        assertEquals(1, node.opened.get());
        assertEquals(0, pool.inUse());
        assertEquals(1, pool.idleCount());
    }

    @Test
    public void neverHandsOutMoreThanMaxSizeAndTimesOut() throws Exception {
        FakeNode node = new FakeNode();
        ConnectionPool pool = pool(node, 1, 100);
        Connection first = pool.acquire();
        try {
            pool.acquire();
            fail("expected a timeout");
        } catch (ConnectionPool.PoolTimeoutException e) {
            assertTrue(e.getMessage().contains("max-size=1"));
        }
        first.close();
        pool.acquire().close(); // works again once it is back
        assertEquals(1, node.opened.get());
    }

    @Test
    public void aWaitingThreadGetsTheConnectionWhenItIsReturned() throws Exception {
        final ConnectionPool pool = pool(new FakeNode(), 1, 5000);
        Connection first = pool.acquire();
        final CountDownLatch got = new CountDownLatch(1);
        Thread waiter = new Thread(() -> {
            try {
                pool.acquire().close();
                got.countDown();
            } catch (SQLException ignored) {
            }
        });
        waiter.start();
        Thread.sleep(100);
        assertEquals(1, got.getCount());
        first.close();
        assertTrue(got.await(2, java.util.concurrent.TimeUnit.SECONDS));
    }

    @Test
    public void returningRollsBackAnOpenTransactionAndRestoresTheState() throws Exception {
        FakeNode node = new FakeNode();
        ConnectionPool pool = pool(node, 1, 100);
        Connection c = pool.acquire();
        c.setAutoCommit(false);
        c.setReadOnly(true);
        c.close();

        FakeNode.Conn raw = node.only();
        assertEquals(1, raw.rollbacks.get());
        assertTrue(raw.autoCommit);
        assertFalse(raw.readOnly);
        assertFalse("must go back to the pool, not be closed", raw.closed);
    }

    @Test
    public void closingTwiceFreesOnlyOneSlot() throws Exception {
        ConnectionPool pool = pool(new FakeNode(), 1, 100);
        Connection c = pool.acquire();
        c.close();
        c.close();
        Connection again = pool.acquire();
        try {
            pool.acquire();
            fail("the second close must not have freed an extra slot");
        } catch (ConnectionPool.PoolTimeoutException expected) {
        }
        again.close();
    }

    @Test
    public void aReturnedConnectionCannotBeUsed() throws Exception {
        ConnectionPool pool = pool(new FakeNode(), 1, 100);
        Connection c = pool.acquire();
        assertFalse(c.isClosed());
        c.close();
        assertTrue(c.isClosed());
        try {
            c.getAutoCommit();
            fail();
        } catch (SQLException e) {
            assertTrue(e.getMessage().contains("returned to the pool"));
        }
    }

    @Test
    public void aConnectionClosedByTheServerIsReplaced() throws Exception {
        FakeNode node = new FakeNode();
        ConnectionPool pool = pool(node, 1, 100);
        pool.acquire().close();
        node.only().closed = true; // died while idle
        pool.acquire().close();
        assertEquals(2, node.opened.get());
    }

    @Test
    public void aFailedOpenDoesNotLeakASlot() throws Exception {
        FakeNode node = new FakeNode();
        ConnectionPool pool = pool(node, 1, 100);
        node.down = true;
        for (int i = 0; i < 3; i++) {
            try {
                pool.acquire();
                fail();
            } catch (SQLException e) {
                assertEquals("node is down", e.getMessage());
            }
        }
        assertEquals(0, pool.inUse());
        node.down = false;
        pool.acquire().close();
    }

    @Test
    public void closingThePoolClosesIdleConnectionsAndRejectsNewOnes() throws Exception {
        FakeNode node = new FakeNode();
        ConnectionPool pool = pool(node, 2, 100);
        pool.acquire().close();
        Connection out = pool.acquire();
        pool.close();
        assertTrue(node.only().closed == false); // still handed out
        out.close();                              // closed when it comes back
        assertTrue(node.only().closed);
        try {
            pool.acquire();
            fail();
        } catch (SQLException e) {
            assertTrue(e.getMessage().contains("closed"));
        }
    }

    @Test
    public void manyThreadsNeverExceedTheLimit() throws Exception {
        final FakeNode node = new FakeNode();
        final ConnectionPool pool = pool(node, 3, 5000);
        final AtomicInteger concurrent = new AtomicInteger();
        final AtomicInteger peak = new AtomicInteger();
        final List<Throwable> errors = new ArrayList<>();
        List<Thread> threads = new ArrayList<>();
        for (int t = 0; t < 8; t++) {
            Thread thread = new Thread(() -> {
                try {
                    for (int i = 0; i < 200; i++) {
                        try (Connection c = pool.acquire()) {
                            int now = concurrent.incrementAndGet();
                            peak.accumulateAndGet(now, Math::max);
                            Thread.yield();
                            concurrent.decrementAndGet();
                        }
                    }
                } catch (Throwable e) {
                    synchronized (errors) {
                        errors.add(e);
                    }
                }
            });
            threads.add(thread);
            thread.start();
        }
        for (Thread thread : threads) thread.join();
        assertTrue(errors.toString(), errors.isEmpty());
        assertTrue("peak " + peak.get(), peak.get() <= 3);
        assertTrue("opened " + node.opened.get(), node.opened.get() <= 3);
        assertEquals(0, pool.inUse());
    }
}
