package io.github.str4ng3r.connection;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * A small bounded connection pool for one database node.
 *
 * <p>{@link #acquire()} hands out a connection whose {@code close()} gives it back to the pool
 * instead of closing it. When it comes back, an open transaction is rolled back and
 * auto-commit and read-only are restored, so the next user finds it clean. Idle connections that
 * have rested for a few seconds are validated with {@code isValid} before being reused.
 */
final class ConnectionPool implements AutoCloseable {

    interface Factory {
        Connection open() throws SQLException;
    }

    /** The pool was full for longer than the configured timeout. The node itself may be healthy. */
    static final class PoolTimeoutException extends SQLException {
        PoolTimeoutException(String message) {
            super(message);
        }
    }

    private static final long VALIDATE_AFTER_NANOS = TimeUnit.SECONDS.toNanos(5);
    private static final int VALIDATION_TIMEOUT_SECONDS = 2;

    private static final class Idle {
        final Connection connection;
        final long since = System.nanoTime();

        Idle(Connection connection) {
            this.connection = connection;
        }
    }

    private final String name;
    private final Factory factory;
    private final int maxSize;
    private final long timeoutMs;
    private final Semaphore permits;
    private final ConcurrentLinkedDeque<Idle> idle = new ConcurrentLinkedDeque<>();
    private volatile boolean closed;

    ConnectionPool(String name, Factory factory, int maxSize, long timeoutMs) {
        if (maxSize < 1) throw new IllegalArgumentException("pool max-size must be at least 1");
        this.name = name;
        this.factory = factory;
        this.maxSize = maxSize;
        this.timeoutMs = timeoutMs;
        this.permits = new Semaphore(maxSize, true);
    }

    Connection acquire() throws SQLException {
        if (closed) throw new SQLException("The connection pool for " + name + " is closed");
        try {
            if (!permits.tryAcquire(timeoutMs, TimeUnit.MILLISECONDS))
                throw new PoolTimeoutException("Timed out after " + timeoutMs + " ms waiting for a connection to "
                        + name + " (pool max-size=" + maxSize + ")");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new SQLException("Interrupted while waiting for a connection to " + name, e);
        }
        boolean handedOut = false;
        try {
            Connection raw = takeIdleOrOpen();
            Connection lease = lease(raw);
            handedOut = true;
            return lease;
        } finally {
            if (!handedOut) permits.release();
        }
    }

    /** Connections currently handed out. */
    int inUse() {
        return maxSize - permits.availablePermits();
    }

    int idleCount() {
        return idle.size();
    }

    @Override
    public void close() {
        closed = true;
        drainIdle();
    }

    // -------------------------------------------------------------------------

    private Connection takeIdleOrOpen() throws SQLException {
        Idle candidate;
        while ((candidate = idle.pollFirst()) != null) {
            if (usable(candidate)) return candidate.connection;
            closeQuietly(candidate.connection);
        }
        return factory.open();
    }

    private static boolean usable(Idle candidate) {
        try {
            if (candidate.connection.isClosed()) return false;
            if (System.nanoTime() - candidate.since < VALIDATE_AFTER_NANOS) return true;
            return candidate.connection.isValid(VALIDATION_TIMEOUT_SECONDS);
        } catch (SQLException e) {
            return false;
        }
    }

    private void giveBack(Connection raw) {
        try {
            try {
                if (!raw.getAutoCommit()) {
                    raw.rollback();
                    raw.setAutoCommit(true);
                }
                if (raw.isReadOnly()) raw.setReadOnly(false);
            } catch (SQLException e) {
                closeQuietly(raw); // cannot be trusted anymore
                return;
            }
            if (closed) {
                closeQuietly(raw);
                return;
            }
            idle.addFirst(new Idle(raw));
            if (closed) drainIdle(); // closed while we were adding it
        } finally {
            permits.release();
        }
    }

    private void drainIdle() {
        Idle i;
        while ((i = idle.pollFirst()) != null) closeQuietly(i.connection);
    }

    private static void closeQuietly(Connection c) {
        try {
            c.close();
        } catch (SQLException ignored) {
            // nothing useful to do
        }
    }

    private Connection lease(Connection raw) {
        final AtomicBoolean returned = new AtomicBoolean();
        InvocationHandler handler = new InvocationHandler() {
            @Override
            public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
                switch (method.getName()) {
                    case "close":
                        if (returned.compareAndSet(false, true)) giveBack(raw);
                        return null;
                    case "isClosed":
                        return returned.get();
                    case "hashCode":
                        return System.identityHashCode(proxy);
                    case "equals":
                        return proxy == args[0];
                    case "toString":
                        return "PooledConnection[" + name + "]";
                    default:
                        if (returned.get())
                            throw new SQLException("This connection was already returned to the pool");
                        try {
                            return method.invoke(raw, args);
                        } catch (InvocationTargetException e) {
                            throw e.getCause();
                        }
                }
            }
        };
        return (Connection) Proxy.newProxyInstance(Connection.class.getClassLoader(),
                new Class<?>[]{Connection.class}, handler);
    }
}
