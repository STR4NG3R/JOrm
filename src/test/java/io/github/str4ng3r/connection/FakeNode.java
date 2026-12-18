package io.github.str4ng3r.connection;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

/** A database node for tests: hands out fake connections and records what was done to them. */
class FakeNode implements ConnectionPool.Factory {

    static class Conn {
        volatile boolean autoCommit = true;
        volatile boolean readOnly;
        volatile boolean closed;
        volatile boolean valid = true;
        volatile int isolation = Connection.TRANSACTION_READ_COMMITTED;
        final AtomicInteger commits = new AtomicInteger();
        final AtomicInteger rollbacks = new AtomicInteger();
    }

    final AtomicInteger attempts = new AtomicInteger();
    final AtomicInteger opened = new AtomicInteger();
    /** Statements prepared on this node; each one fails on purpose (there is no real database). */
    final AtomicInteger statements = new AtomicInteger();
    final List<Conn> connections = new CopyOnWriteArrayList<>();
    volatile boolean down;

    @Override
    public Connection open() throws SQLException {
        attempts.incrementAndGet();
        if (down) throw new SQLException("node is down");
        opened.incrementAndGet();
        final Conn state = new Conn();
        connections.add(state);
        InvocationHandler handler = (proxy, method, args) -> {
            switch (method.getName()) {
                case "getAutoCommit": return state.autoCommit;
                case "setAutoCommit": state.autoCommit = (Boolean) args[0]; return null;
                case "isReadOnly": return state.readOnly;
                case "setReadOnly": state.readOnly = (Boolean) args[0]; return null;
                case "isClosed": return state.closed;
                case "isValid": return state.valid;
                case "close": state.closed = true; return null;
                case "commit": state.commits.incrementAndGet(); return null;
                case "rollback": state.rollbacks.incrementAndGet(); return null;
                case "getTransactionIsolation": return state.isolation;
                case "setTransactionIsolation": state.isolation = (Integer) args[0]; return null;
                case "prepareStatement":
                    statements.incrementAndGet();
                    throw new SQLException("fake node: no database behind it");
                case "hashCode": return System.identityHashCode(proxy);
                case "equals": return proxy == args[0];
                case "toString": return "FakeConnection";
                default:
                    Class<?> t = method.getReturnType();
                    if (t == boolean.class) return false;
                    if (t == int.class) return 0;
                    return null;
            }
        };
        return (Connection) Proxy.newProxyInstance(Connection.class.getClassLoader(),
                new Class<?>[]{Connection.class}, handler);
    }

    Conn only() {
        if (connections.size() != 1) throw new AssertionError("expected one connection, got " + connections.size());
        return connections.get(0);
    }

    static List<ConnectionPool.Factory> factories(FakeNode... nodes) {
        return new ArrayList<ConnectionPool.Factory>(java.util.Arrays.asList(nodes));
    }
}
