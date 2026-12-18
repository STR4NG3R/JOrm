import io.github.str4ng3r.cache.QueryCache;
import io.github.str4ng3r.cache.RedisCacheProvider;
import io.github.str4ng3r.common.Selector;
import org.junit.AfterClass;
import org.junit.BeforeClass;
import org.junit.Test;
import org.testcontainers.containers.GenericContainer;
import redis.clients.jedis.Jedis;
import redis.clients.jedis.JedisPool;

import java.io.NotSerializableException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static junit.framework.TestCase.*;

/** {@link RedisCacheProvider} against a real Redis started by Testcontainers. */
public class RedisCacheProviderTest {

    private static GenericContainer<?> redis;
    private static JedisPool pool;

    @BeforeClass
    public static void start() {
        System.setProperty("api.version", "1.44");
        redis = new GenericContainer<>("redis:7-alpine").withExposedPorts(6379);
        redis.start();
        pool = new JedisPool(redis.getHost(), redis.getFirstMappedPort());
    }

    @AfterClass
    public static void stop() {
        if (pool != null) pool.close();
        if (redis != null) redis.stop();
    }

    private static RedisCacheProvider provider(String prefix) {
        return new RedisCacheProvider(pool, new io.github.str4ng3r.cache.JavaSerializer(), prefix);
    }

    @Test
    public void storesAndReadsBackAList() throws Exception {
        RedisCacheProvider cache = provider("t1:");
        cache.put("k", new ArrayList<>(Arrays.asList("a", "b")), 60_000, Arrays.asList("users"));
        assertEquals(Arrays.asList("a", "b"), cache.get("k"));
        assertNull(cache.get("missing"));
    }

    @Test
    public void entriesExpireWithTheirTtl() throws Exception {
        RedisCacheProvider cache = provider("t2:");
        cache.put("k", new ArrayList<>(Arrays.asList("a")), 150, Arrays.asList("users"));
        assertNotNull(cache.get("k"));
        Thread.sleep(300);
        assertNull(cache.get("k"));
    }

    @Test
    public void invalidatingATableDropsOnlyTheQueriesThatReadIt() throws Exception {
        RedisCacheProvider cache = provider("t3:");
        cache.put("users-only", new ArrayList<>(Arrays.asList("u")), 60_000, Arrays.asList("users"));
        cache.put("orders-only", new ArrayList<>(Arrays.asList("o")), 60_000, Arrays.asList("orders"));
        cache.put("joined", new ArrayList<>(Arrays.asList("j")), 60_000, Arrays.asList("users", "orders"));

        cache.invalidate("users");
        assertNull(cache.get("users-only"));
        assertNull(cache.get("joined"));
        assertNotNull(cache.get("orders-only"));

        cache.invalidate("orders");
        assertNull(cache.get("orders-only"));
        try (Jedis jedis = pool.getResource()) {
            assertTrue("the table indexes are removed too", jedis.keys("t3:*").isEmpty());
        }
    }

    @Test
    public void clearOnlyRemovesItsOwnKeys() throws Exception {
        RedisCacheProvider cache = provider("t4:");
        cache.put("k", new ArrayList<>(Arrays.asList("a")), 60_000, Arrays.asList("users"));
        try (Jedis jedis = pool.getResource()) {
            jedis.set("other-app:key", "keep me");
        }
        cache.clear();
        assertNull(cache.get("k"));
        try (Jedis jedis = pool.getResource()) {
            assertEquals("keep me", jedis.get("other-app:key"));
            assertTrue(jedis.keys("t4:*").isEmpty());
        }
    }

    @Test
    public void aRowThatCannotBeSerializedGivesAClearMessage() throws Exception {
        RedisCacheProvider cache = provider("t5:");
        List<Object> rows = Collections.<Object>singletonList(new Object());
        try {
            cache.put("k", rows, 60_000, Arrays.asList("users"));
            fail();
        } catch (NotSerializableException e) {
            assertTrue(e.getMessage(), e.getMessage().contains("Serializable"));
        }
    }

    @Test
    public void worksBehindTheQueryCacheAndSurvivesAnotherInstance() throws Exception {
        Selector s = new Selector().select("users", "id").where("role = :r", p -> p.put("r", "admin"));
        AtomicInteger loads = new AtomicInteger();
        QueryCache first = new QueryCache(provider("t6:"), 60_000, e -> fail(e.toString()));
        QueryCache second = new QueryCache(provider("t6:"), 60_000, e -> fail(e.toString())); // "another application instance"

        first.select(s, String.class, 0, () -> Arrays.asList("r" + loads.incrementAndGet()));
        assertEquals("shared through Redis", "r1",
                second.select(s, String.class, 0, () -> Arrays.asList("r" + loads.incrementAndGet())).get(0));

        second.invalidate(Arrays.asList("users"));
        assertEquals("r2", first.select(s, String.class, 0, () -> Arrays.asList("r" + loads.incrementAndGet())).get(0));
    }
}
