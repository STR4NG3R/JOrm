import io.github.str4ng3r.cache.CacheProvider;
import io.github.str4ng3r.cache.InMemoryCache;
import io.github.str4ng3r.cache.QueryCache;
import io.github.str4ng3r.common.Join;
import io.github.str4ng3r.common.Selector;
import org.junit.Test;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static junit.framework.TestCase.*;

/** The cache key must change with anything that changes the result, and a broken cache must not break reads. */
public class QueryCacheTest {

    private static Selector byRole(String role) {
        return new Selector().select("users", "id", "name").where("role = :role", p -> p.put("role", role));
    }

    private static QueryCache cache(long ttlMs) {
        return new QueryCache(new InMemoryCache(100), ttlMs, e -> fail("unexpected cache error: " + e));
    }

    /** A loader that counts how many times it hit the "database". */
    private static final class Loads implements QueryCache.Loader<String> {
        final AtomicInteger count = new AtomicInteger();

        public List<String> load() {
            return Arrays.asList("row" + count.incrementAndGet());
        }
    }

    // ---- key ------------------------------------------------------------------

    @Test
    public void sameQuerySameKey() throws Exception {
        assertEquals(QueryCache.key(dao.UserDao.class, byRole("admin")),
                QueryCache.key(dao.UserDao.class, byRole("admin")));
        Selector s = byRole("admin");
        assertEquals("building the key must not change the selector",
                QueryCache.key(dao.UserDao.class, s), QueryCache.key(dao.UserDao.class, s));
    }

    @Test
    public void otherParametersOtherKey() throws Exception {
        assertFalse(QueryCache.key(dao.UserDao.class, byRole("admin"))
                .equals(QueryCache.key(dao.UserDao.class, byRole("user"))));
    }

    @Test
    public void collectionsCountByElementsAndOrder() throws Exception {
        String ab = QueryCache.key(dao.UserDao.class, new Selector().select("users", "id")
                .where("id IN (:ids)", p -> p.put("ids", Arrays.asList(1, 2))));
        String abc = QueryCache.key(dao.UserDao.class, new Selector().select("users", "id")
                .where("id IN (:ids)", p -> p.put("ids", Arrays.asList(1, 2, 3))));
        String ba = QueryCache.key(dao.UserDao.class, new Selector().select("users", "id")
                .where("id IN (:ids)", p -> p.put("ids", Arrays.asList(2, 1))));
        assertFalse(ab.equals(abc));
        assertFalse(ab.equals(ba));
    }

    @Test
    public void otherEntityOtherKey() throws Exception {
        assertFalse(QueryCache.key(dao.UserDao.class, byRole("admin"))
                .equals(QueryCache.key(dao.UuidItem.class, byRole("admin"))));
    }

    // ---- behaviour ------------------------------------------------------------

    @Test
    public void aSecondIdenticalQueryIsServedFromTheCache() throws Exception {
        QueryCache cache = cache(60_000);
        Loads loads = new Loads();
        assertEquals("row1", cache.select(byRole("admin"), String.class, 0, loads).get(0));
        assertEquals("hit", "row1", cache.select(byRole("admin"), String.class, 0, loads).get(0));
        assertEquals("other parameters are a miss", "row2", cache.select(byRole("user"), String.class, 0, loads).get(0));
        assertEquals(2, loads.count.get());
    }

    @Test
    public void invalidatingATableDropsItsQueriesAndThoseThatJoinIt() throws Exception {
        QueryCache cache = cache(60_000);
        Loads loads = new Loads();
        Selector plain = byRole("admin");
        Selector joined = new Selector().select("users u", "u.id").join(Join.LEFT, "orders o", "o.userId = u.id")
                .where("u.id = :id", p -> p.put("id", 1));
        cache.select(plain, String.class, 0, loads);
        cache.select(joined, String.class, 0, loads);

        cache.invalidate(Arrays.asList("orders"));
        cache.select(plain, String.class, 0, loads);   // untouched: still a hit
        cache.select(joined, String.class, 0, loads);  // reloaded
        assertEquals(3, loads.count.get());

        cache.invalidate(Arrays.asList("users"));
        cache.select(plain, String.class, 0, loads);
        assertEquals(4, loads.count.get());
    }

    @Test
    public void entriesExpireAndAQueryCanOverrideTheTtl() throws Exception {
        QueryCache cache = cache(60_000);
        Loads loads = new Loads();
        cache.select(byRole("admin"), String.class, 80, loads);   // short TTL for this query
        cache.select(byRole("user"), String.class, 0, loads);     // default TTL
        Thread.sleep(150);
        cache.select(byRole("admin"), String.class, 80, loads);   // expired
        cache.select(byRole("user"), String.class, 0, loads);     // still fresh
        assertEquals(3, loads.count.get());
    }

    @Test
    public void theCachedListCannotBeModified() throws Exception {
        QueryCache cache = cache(60_000);
        List<String> rows = cache.select(byRole("admin"), String.class, 0, new Loads());
        try {
            rows.add("x");
            fail();
        } catch (UnsupportedOperationException expected) {
        }
    }

    @Test
    public void aFailingLoaderIsNotCached() throws Exception {
        QueryCache cache = cache(60_000);
        try {
            cache.select(byRole("admin"), String.class, 0, () -> {
                throw new SQLException("db down");
            });
            fail();
        } catch (SQLException expected) {
        }
        assertEquals("row1", cache.select(byRole("admin"), String.class, 0, new Loads()).get(0));
    }

    @Test
    public void aBrokenCacheNeverBreaksTheQuery() throws Exception {
        CacheProvider broken = new CacheProvider() {
            public Object get(String key) throws Exception {
                throw new java.io.IOException("redis is down");
            }

            public void put(String key, Object value, long ttlMs, Collection<String> tables) throws Exception {
                throw new java.io.IOException("redis is down");
            }

            public void invalidate(String table) throws Exception {
                throw new java.io.IOException("redis is down");
            }

            public void clear() throws Exception {
                throw new java.io.IOException("redis is down");
            }
        };
        List<Exception> errors = new ArrayList<>();
        QueryCache cache = new QueryCache(broken, 60_000, errors::add);
        Loads loads = new Loads();

        assertEquals("row1", cache.select(byRole("admin"), String.class, 0, loads).get(0));
        assertEquals("every call goes to the database", "row2", cache.select(byRole("admin"), String.class, 0, loads).get(0));
        cache.invalidate(Arrays.asList("users")); // must not throw
        assertEquals(5, errors.size()); // get+put twice, then the invalidation
    }
}
