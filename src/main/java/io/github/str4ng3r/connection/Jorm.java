package io.github.str4ng3r.connection;

import io.github.str4ng3r.cache.CacheSettings;
import io.github.str4ng3r.cache.QueryCache;
import io.github.str4ng3r.common.Delete;
import io.github.str4ng3r.common.Selector;
import io.github.str4ng3r.common.Update;
import io.github.str4ng3r.exceptions.InvalidCurrentPageException;
import io.github.str4ng3r.exceptions.InvalidSqlGenerationException;
import io.github.str4ng3r.sql.CursorPage;
import io.github.str4ng3r.sql.OffsetPage;
import io.github.str4ng3r.sql.Runner;

import java.io.IOException;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * Opens, pools and closes the connections for you, from {@code jorm.properties}, and offers the
 * methods of {@code Runner}. Each call takes a free connection from the pool and gives it back.
 *
 * <pre>
 * jorm.datasource.url=jdbc:mysql://primary:3306/app
 * jorm.datasource.username=app
 * jorm.datasource.password=${DB_PASS}
 * jorm.datasource.pool.max-size=10
 * jorm.datasource.replicas=jdbc:mysql://replica1:3306/app,jdbc:mysql://replica2:3306/app
 * </pre>
 *
 * Create one instance when the application starts, share it between threads and call
 * {@link #close()} when it stops:
 *
 * <pre>
 * Jorm jorm = Jorm.fromProperties();
 * List&lt;UserDao&gt; users = jorm.select(selector, UserDao.class);
 * jorm.insert(UserDao.class, user);
 * jorm.inTransaction(tx -&gt; {
 *     tx.insert(UserDao.class, user);
 *     tx.insert(OrderDao.class, order);
 * });
 * </pre>
 *
 * <p>Selects go to the replicas in turn (read-only connections); with no replicas configured they
 * use the primary. Inserts, updates, deletes and transactions use the primary. Replicas can lag
 * behind the primary, so a read that must see a write you just made belongs in {@link #primary()}.
 * A replica that fails to connect is skipped for {@code replica-retry-ms}; when none is available
 * the read goes to the primary unless {@code fallback-to-primary=false}.
 *
 * <p>Separate calls use separate connections and are not atomic together: use
 * {@link #transaction} for that.
 *
 * <p>{@link #cachedSelect} keeps the result of a query in a cache (internal, Caffeine, Redis...,
 * see {@link #setCache}). Writes made through this class drop the cached queries of the tables
 * they touched, right after they commit.
 */
public final class Jorm implements Queries, AutoCloseable {

    private static final class Node {
        final String name;
        final ConnectionPool pool;
        volatile boolean marked;
        volatile long downUntilNanos;

        Node(String name, ConnectionPool pool) {
            this.name = name;
            this.pool = pool;
        }

        boolean isDown() {
            return marked && System.nanoTime() - downUntilNanos < 0;
        }

        void markDown(long retryMs) {
            downUntilNanos = System.nanoTime() + retryMs * 1_000_000L;
            marked = true;
        }

        void markUp() {
            marked = false;
        }
    }

    private final JormConfig config;
    private final Node primary;
    private final List<Node> replicas;
    private final boolean fallbackToPrimary;
    private final long replicaRetryMs;
    private final AtomicInteger next = new AtomicInteger();
    private volatile QueryCache cache;

    Jorm(JormConfig config, ConnectionPool.Factory primary, List<ConnectionPool.Factory> replicas,
         int maxSize, long timeoutMs, boolean fallbackToPrimary, long replicaRetryMs) {
        this.config = config;
        this.primary = new Node("primary", new ConnectionPool("primary", primary, maxSize, timeoutMs));
        List<Node> nodes = new ArrayList<>();
        for (int i = 0; i < replicas.size(); i++) {
            String name = "replica " + (i + 1);
            nodes.add(new Node(name, new ConnectionPool(name, replicas.get(i), maxSize, timeoutMs)));
        }
        this.replicas = Collections.unmodifiableList(nodes);
        this.fallbackToPrimary = fallbackToPrimary;
        this.replicaRetryMs = replicaRetryMs;
    }

    /** Builds it from {@code jorm.properties} (see {@link JormConfig#load()}). */
    public static Jorm fromProperties() throws IOException {
        return fromConfig(JormConfig.load());
    }

    public static Jorm fromConfig(JormConfig config) {
        String url = config.get("jorm.datasource.url");
        if (url == null || url.isEmpty()) throw new IllegalStateException("jorm.datasource.url is required");
        String driver = config.get("jorm.datasource.driver");
        if (driver != null && !driver.isEmpty()) {
            try {
                Class.forName(driver);
            } catch (ClassNotFoundException e) {
                throw new IllegalStateException("jorm.datasource.driver: class not found: " + driver, e);
            }
        }
        String user = config.get("jorm.datasource.username");
        String password = config.get("jorm.datasource.password");

        List<ConnectionPool.Factory> replicaFactories = new ArrayList<>();
        String replicaList = config.get("jorm.datasource.replicas");
        if (replicaList != null && !replicaList.trim().isEmpty()) {
            String replicaUser = config.get("jorm.datasource.replicas-username", user);
            String replicaPassword = config.get("jorm.datasource.replicas-password", password);
            for (String replicaUrl : replicaList.split(","))
                if (!replicaUrl.trim().isEmpty())
                    replicaFactories.add(factory(replicaUrl.trim(), replicaUser, replicaPassword));
        }

        return new Jorm(config, factory(url, user, password), replicaFactories,
                config.getInt("jorm.datasource.pool.max-size", 10),
                config.getLong("jorm.datasource.pool.timeout-ms", 30_000),
                config.getBoolean("jorm.datasource.fallback-to-primary", true),
                config.getLong("jorm.datasource.replica-retry-ms", 10_000));
    }

    private static ConnectionPool.Factory factory(String url, String user, String password) {
        return () -> user == null || user.isEmpty()
                ? DriverManager.getConnection(url)
                : DriverManager.getConnection(url, user, password);
    }

    public JormConfig getConfig() {
        return config;
    }

    // -------------------------------------------------------------------------
    // Queries: each call takes a connection from the pool and gives it back
    // -------------------------------------------------------------------------

    /** Selects go to a replica (the primary when there are none); writes go to the primary. */
    private final Pooled replicaReads = new Pooled(true);
    /** Everything goes to the primary. */
    private final Pooled primaryReads = new Pooled(false);

    /**
     * The same methods, with the selects on the primary. Use it for a read that must see a write
     * you just made, since replicas can lag behind.
     */
    public Queries primary() {
        return primaryReads;
    }

    @Override
    public <T> List<T> select(Selector selector, Class<T> type) throws SQLException, InvalidSqlGenerationException {
        return replicaReads.select(selector, type);
    }

    @Override
    public <T> List<T> select(Selector selector, Function<ResultSet, T> mapper)
            throws SQLException, InvalidSqlGenerationException {
        return replicaReads.select(selector, mapper);
    }

    @Override
    public <T> OffsetPage<T> selectPaginated(int currentPage, int pageSize, Selector selector, Class<T> type)
            throws SQLException, InvalidSqlGenerationException, InvalidCurrentPageException {
        return replicaReads.selectPaginated(currentPage, pageSize, selector, type);
    }

    @Override
    public <T> OffsetPage<T> selectPaginated(int currentPage, int pageSize, Selector selector,
                                             Function<ResultSet, T> mapper)
            throws SQLException, InvalidSqlGenerationException, InvalidCurrentPageException {
        return replicaReads.selectPaginated(currentPage, pageSize, selector, mapper);
    }

    @Override
    public <T> CursorPage<T> selectCursor(int pageSize, String cursor, Selector selector, Class<T> type)
            throws SQLException, InvalidSqlGenerationException {
        return replicaReads.selectCursor(pageSize, cursor, selector, type);
    }

    @Override
    public <T> CursorPage<T> selectCursor(int pageSize, String cursor, Selector selector,
                                          Function<ResultSet, T> mapper)
            throws SQLException, InvalidSqlGenerationException {
        return replicaReads.selectCursor(pageSize, cursor, selector, mapper);
    }

    @Override
    public <T> int insert(Class<T> type, T entity)
            throws SQLException, InvalidSqlGenerationException, IllegalAccessException {
        return replicaReads.insert(type, entity);
    }

    @Override
    public <T> void insert(Class<T> type, List<T> entities, int batchSize)
            throws SQLException, InvalidSqlGenerationException, IllegalAccessException {
        replicaReads.insert(type, entities, batchSize);
    }

    @Override
    public int update(Update update) throws SQLException, InvalidSqlGenerationException {
        return replicaReads.update(update);
    }

    @Override
    public int delete(Delete delete, boolean hardDelete) throws SQLException, InvalidSqlGenerationException {
        return replicaReads.delete(delete, hardDelete);
    }

    @Override
    public <T> int delete(T entity, boolean hardDelete) throws SQLException, InvalidSqlGenerationException {
        return replicaReads.delete(entity, hardDelete);
    }

    /** One call = one leased connection, returned to the pool before the method returns. */
    private final class Pooled implements Queries {
        private final boolean readsOnReplica;

        Pooled(boolean readsOnReplica) {
            this.readsOnReplica = readsOnReplica;
        }

        private Connection forRead() throws SQLException {
            return readsOnReplica ? readConnection() : connection();
        }

        /** A runner for a select; {@code withCount()} on a cursor page takes its own connection. */
        private <T> Runner<T> reader(Connection c) {
            return new Runner<T>(c).countWith(this::forRead);
        }

        /** A runner for a write: each statement auto-commits, so the cache is invalidated right away. */
        private <T> Runner<T> writer(Connection c) {
            return new Runner<T>(c).onWrite(Jorm.this::invalidateTable);
        }

        @Override
        public <T> List<T> select(Selector selector, Class<T> type) throws SQLException, InvalidSqlGenerationException {
            try (Connection c = forRead()) {
                return this.<T>reader(c).select(selector, type);
            }
        }

        @Override
        public <T> List<T> select(Selector selector, Function<ResultSet, T> mapper)
                throws SQLException, InvalidSqlGenerationException {
            try (Connection c = forRead()) {
                return this.<T>reader(c).select(selector, mapper);
            }
        }

        @Override
        public <T> OffsetPage<T> selectPaginated(int currentPage, int pageSize, Selector selector, Class<T> type)
                throws SQLException, InvalidSqlGenerationException, InvalidCurrentPageException {
            try (Connection c = forRead()) {
                return this.<T>reader(c).selectPaginated(currentPage, pageSize, selector, type);
            }
        }

        @Override
        public <T> OffsetPage<T> selectPaginated(int currentPage, int pageSize, Selector selector,
                                                 Function<ResultSet, T> mapper)
                throws SQLException, InvalidSqlGenerationException, InvalidCurrentPageException {
            try (Connection c = forRead()) {
                return this.<T>reader(c).selectPaginated(currentPage, pageSize, selector, mapper);
            }
        }

        @Override
        public <T> CursorPage<T> selectCursor(int pageSize, String cursor, Selector selector, Class<T> type)
                throws SQLException, InvalidSqlGenerationException {
            try (Connection c = forRead()) {
                return this.<T>reader(c).selectCursor(pageSize, cursor, selector, type);
            }
        }

        @Override
        public <T> CursorPage<T> selectCursor(int pageSize, String cursor, Selector selector,
                                              Function<ResultSet, T> mapper)
                throws SQLException, InvalidSqlGenerationException {
            try (Connection c = forRead()) {
                return this.<T>reader(c).selectCursor(pageSize, cursor, selector, mapper);
            }
        }

        @Override
        public <T> int insert(Class<T> type, T entity)
                throws SQLException, InvalidSqlGenerationException, IllegalAccessException {
            try (Connection c = connection()) {
                return this.<T>writer(c).insert(type, entity);
            }
        }

        @Override
        public <T> void insert(Class<T> type, List<T> entities, int batchSize)
                throws SQLException, InvalidSqlGenerationException, IllegalAccessException {
            try (Connection c = connection()) {
                this.<T>writer(c).insert(type, entities, batchSize);
            }
        }

        @Override
        public int update(Update update) throws SQLException, InvalidSqlGenerationException {
            try (Connection c = connection()) {
                return writer(c).update(update);
            }
        }

        @Override
        public int delete(Delete delete, boolean hardDelete) throws SQLException, InvalidSqlGenerationException {
            try (Connection c = connection()) {
                return writer(c).delete(delete, hardDelete);
            }
        }

        @Override
        public <T> int delete(T entity, boolean hardDelete) throws SQLException, InvalidSqlGenerationException {
            try (Connection c = connection()) {
                return this.<T>writer(c).delete(entity, hardDelete);
            }
        }
    }

    // -------------------------------------------------------------------------
    // Transactions: several calls on one connection
    // -------------------------------------------------------------------------

    /**
     * Runs {@code work} on the primary in one transaction: commit when it returns, rollback when it
     * throws. {@code tx} has the same methods as this class. Returns what the lambda returns, only
     * if the transaction commits. Anything thrown that is not an {@link SQLException} is wrapped in
     * one, as in {@code Runner.transaction}.
     */
    public <R> R transaction(Work<R> work) throws SQLException {
        return transaction(null, work);
    }

    public <R> R transaction(Runner.ISOLATION isolation, Work<R> work) throws SQLException {
        Connection c = connection();
        Integer previousIsolation = null;
        try {
            if (isolation != null) {
                previousIsolation = c.getTransactionIsolation();
                c.setTransactionIsolation(isolation.value());
            }
            c.setAutoCommit(false);
            try {
                Transaction tx = new Transaction(c);
                R result = call(work, tx);
                c.commit();
                invalidate(tx.writtenTables()); // only after the commit, and never when it was rolled back
                return result;
            } catch (SQLException e) {
                rollbackQuietly(c, e);
                throw e;
            }
        } finally {
            try {
                c.setAutoCommit(true); // the transaction is over: nothing is left to roll back
                if (previousIsolation != null) c.setTransactionIsolation(previousIsolation);
            } catch (SQLException ignored) {
                // the pool discards connections it cannot reset
            }
            c.close();
        }
    }

    /** Same as {@link #transaction(Work)}, for work that returns nothing. */
    public void inTransaction(Task task) throws SQLException {
        inTransaction(null, task);
    }

    public void inTransaction(Runner.ISOLATION isolation, Task task) throws SQLException {
        transaction(isolation, tx -> {
            task.run(tx);
            return null;
        });
    }

    /**
     * A connection to the primary, for code that wants to manage it (for example a
     * {@code MigrationRunner}). Close it to return it to the pool.
     */
    public Connection connection() throws SQLException {
        return primary.pool.acquire();
    }

    /** A read-only connection to a replica, or to the primary when there are none. Close it to return it. */
    public Connection readConnection() throws SQLException {
        if (replicas.isEmpty()) return primary.pool.acquire();

        int n = replicas.size();
        int start = Math.floorMod(next.getAndIncrement(), n);
        SQLException last = null;
        for (int pass = 0; pass < 2; pass++) {
            // Second pass: nothing else is available, so try the replicas marked down as well.
            if (pass == 1 && fallbackToPrimary) break;
            for (int i = 0; i < n; i++) {
                Node node = replicas.get((start + i) % n);
                if (pass == 0 && node.isDown()) continue;
                try {
                    Connection c = node.pool.acquire();
                    try {
                        c.setReadOnly(true);
                    } catch (SQLException e) {
                        c.close();
                        throw e;
                    }
                    node.markUp();
                    return c;
                } catch (ConnectionPool.PoolTimeoutException e) {
                    last = e; // busy, not broken
                } catch (SQLException e) {
                    last = e;
                    node.markDown(replicaRetryMs);
                }
            }
        }
        if (fallbackToPrimary) return primary.pool.acquire();
        if (last != null) throw last;
        throw new SQLException("No read replica is available");
    }

    // -------------------------------------------------------------------------
    // Cache
    // -------------------------------------------------------------------------

    /**
     * Chooses where cached queries live. The callback receives the settings: set a provider, or
     * register your own {@code get}/{@code put}/{@code invalidate} functions, or set nothing to use
     * the internal in-memory cache.
     *
     * <pre>
     * jorm.setCache(cache -&gt; cache.ttl(Duration.ofMinutes(5)));
     * jorm.setCache(cache -&gt; cache.provider(new RedisCacheProvider(jedisPool)));
     * </pre>
     *
     * Without calling this, the first {@link #cachedSelect} creates the internal cache with a 60
     * second TTL and 1000 entries. Calling it again replaces the cache (the old one is not cleared).
     */
    public Jorm setCache(Consumer<CacheSettings> settings) {
        this.cache = QueryCache.from(settings);
        return this;
    }

    /**
     * Runs {@code selector} on a replica (or the primary when there are none) and caches the rows.
     * The same query with other parameters is another entry. The list is shared: do not modify it
     * or the entities in it.
     */
    public <T> List<T> cachedSelect(Selector selector, Class<T> type) throws SQLException {
        return cachedSelect(selector, type, null);
    }

    /** Same, with a TTL for this query instead of the default one. */
    public <T> List<T> cachedSelect(Selector selector, Class<T> type, Duration ttl) throws SQLException {
        return cache().select(selector, type, ttl == null ? 0 : ttl.toMillis(), () -> {
            try {
                return select(selector, type);
            } catch (InvalidSqlGenerationException e) {
                throw new SQLException(e.getMessage(), e);
            }
        });
    }

    /**
     * Drops the cached queries that read these tables. Writes made through this class already do
     * it; use this for changes made another way (raw SQL, another application, a migration).
     */
    public void invalidateCache(String... tables) {
        cache().invalidate(java.util.Arrays.asList(tables));
    }

    /** Drops every cached query. */
    public void clearCache() throws Exception {
        cache().clear();
    }

    private QueryCache cache() {
        QueryCache current = cache;
        if (current != null) return current;
        synchronized (this) {
            if (cache == null) setCache(s -> { });
            return cache;
        }
    }

    private void invalidate(java.util.Set<String> tables) {
        QueryCache current = cache; // nothing to do if no query was ever cached
        if (current != null && !tables.isEmpty()) current.invalidate(tables);
    }

    private void invalidateTable(String table) {
        QueryCache current = cache;
        if (current != null) current.invalidate(Collections.singletonList(table));
    }

    @Override
    public void close() {
        primary.pool.close();
        for (Node r : replicas) r.pool.close();
    }

    // -------------------------------------------------------------------------

    private static <R> R call(Work<R> work, Transaction tx) throws SQLException {
        try {
            return work.apply(tx);
        } catch (SQLException e) {
            throw e;
        } catch (Exception e) {
            throw new SQLException(e.getMessage(), e);
        }
    }

    private static void rollbackQuietly(Connection c, SQLException cause) {
        try {
            c.rollback();
        } catch (SQLException e) {
            cause.addSuppressed(e);
        }
    }

    // Visible to the tests in this package.
    int primaryInUse() {
        return primary.pool.inUse();
    }

    int replicaInUse(int index) {
        return replicas.get(index).pool.inUse();
    }
}
