import common.QueryCache;
import io.github.str4ng3r.common.Join;
import io.github.str4ng3r.common.Selector;
import org.junit.Test;

import java.util.Arrays;
import java.util.concurrent.atomic.AtomicInteger;

import static junit.framework.TestCase.*;

/** The cache key must change with anything that changes the result. No database needed. */
public class QueryCacheTest {

    private static Selector byRole(String role) {
        return new Selector().select("users", "id", "name").where("role = :role", p -> p.put("role", role));
    }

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

    @Test
    public void getReusesTheValueUntilItExpiresOrIsInvalidated() throws Exception {
        QueryCache cache = new QueryCache(150);
        AtomicInteger loads = new AtomicInteger();
        String admin = QueryCache.key(dao.UserDao.class, byRole("admin"));
        String user = QueryCache.key(dao.UserDao.class, byRole("user"));

        assertEquals("a1", cache.get(admin, () -> "a" + loads.incrementAndGet()));
        assertEquals("hit: the loader is not called again", "a1", cache.get(admin, () -> "a" + loads.incrementAndGet()));
        assertEquals("other parameters are a miss", "u2", cache.get(user, () -> "u" + loads.incrementAndGet()));

        cache.invalidate("orders");
        assertEquals("a1", cache.get(admin, () -> "x"));
        cache.invalidate("users");
        assertEquals("a3", cache.get(admin, () -> "a" + loads.incrementAndGet()));

        Thread.sleep(200);
        assertEquals("expired", "a4", cache.get(admin, () -> "a" + loads.incrementAndGet()));
    }

    @Test
    public void invalidatingATableAlsoClearsQueriesThatJoinIt() throws Exception {
        QueryCache cache = new QueryCache(60_000);
        String joined = QueryCache.key(dao.UserDao.class, new Selector().select("users u", "u.id")
                .join(Join.LEFT, "orders o", "o.userId = u.id").where("u.id = :id", p -> p.put("id", 1)));
        cache.get(joined, () -> "v1");
        cache.invalidate("orders");
        assertEquals("v2", cache.get(joined, () -> "v2"));
    }
}
