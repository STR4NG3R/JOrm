import io.github.str4ng3r.cache.CaffeineCacheProvider;
import io.github.str4ng3r.cache.InMemoryCache;
import io.github.str4ng3r.cache.QueryCache;
import io.github.str4ng3r.common.Selector;
import org.junit.Test;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import static junit.framework.TestCase.*;

/** The in-memory cache, Caffeine and the callback style of {@code setCache}. No Docker needed. */
public class CacheProvidersTest {

    private static final List<String> USERS = Collections.singletonList("users");

    // ---- internal cache -------------------------------------------------------

    @Test
    public void inMemoryEvictsTheLeastRecentlyUsedEntry() {
        InMemoryCache cache = new InMemoryCache(2);
        cache.put("a", "A", 60_000, USERS);
        cache.put("b", "B", 60_000, USERS);
        assertEquals("A", cache.get("a")); // a is now the most recent
        cache.put("c", "C", 60_000, USERS);
        assertNull("b was the least recently used", cache.get("b"));
        assertEquals("A", cache.get("a"));
        assertEquals("C", cache.get("c"));
        assertEquals(2, cache.size());
    }

    @Test
    public void inMemoryExpiresEntries() throws Exception {
        InMemoryCache cache = new InMemoryCache(10);
        cache.put("a", "A", 60, USERS);
        assertEquals("A", cache.get("a"));
        Thread.sleep(120);
        assertNull(cache.get("a"));
        assertEquals("an expired entry is removed when it is looked up", 0, cache.size());
    }

    @Test
    public void inMemoryInvalidatesByTableIgnoringCase() {
        InMemoryCache cache = new InMemoryCache(10);
        cache.put("u", "U", 60_000, Arrays.asList("Users"));
        cache.put("o", "O", 60_000, Arrays.asList("orders"));
        cache.put("both", "B", 60_000, Arrays.asList("users", "orders"));
        cache.invalidate("USERS");
        assertNull(cache.get("u"));
        assertNull(cache.get("both"));
        assertEquals("O", cache.get("o"));
        cache.clear();
        assertNull(cache.get("o"));
    }

    // ---- Caffeine -------------------------------------------------------------

    @Test
    public void caffeineStoresInvalidatesByTableAndExpires() throws Exception {
        CaffeineCacheProvider cache = CaffeineCacheProvider.create(Duration.ofMillis(200), 100);
        cache.put("u", "U", 0, Arrays.asList("users"));
        cache.put("o", "O", 0, Arrays.asList("orders"));
        assertEquals("U", cache.get("u"));

        cache.invalidate("users");
        assertNull(cache.get("u"));
        assertEquals("O", cache.get("o"));

        Thread.sleep(300);
        assertNull("Caffeine applies its own expiry", cache.get("o"));

        cache.put("x", "X", 0, USERS);
        cache.clear();
        assertNull(cache.get("x"));
    }

    // ---- callback style -------------------------------------------------------

    @Test
    public void functionsRegisteredInTheCallbackAreUsed() throws Exception {
        final Map<String, Object> store = new ConcurrentHashMap<>();
        final List<String> invalidated = new ArrayList<>();
        final List<Object> tablesSeen = new ArrayList<>();
        final AtomicInteger loads = new AtomicInteger();

        QueryCache cache = QueryCache.from(c -> c
                .get(store::get)
                .put((key, value, ttlMs, tables) -> {
                    store.put(key, value);
                    tablesSeen.add(new ArrayList<>(tables));
                    assertEquals(60_000, ttlMs);
                })
                .invalidate(table -> {
                    invalidated.add(table);
                    store.clear();
                })
                .ttl(Duration.ofSeconds(60)));

        Selector s = new Selector().select("users", "id").where("role = :r", p -> p.put("r", "admin"));
        cache.select(s, String.class, 0, () -> Arrays.asList("row" + loads.incrementAndGet()));
        cache.select(s, String.class, 0, () -> Arrays.asList("row" + loads.incrementAndGet()));

        assertEquals("second call is a hit", 1, loads.get());
        assertEquals(1, store.size());
        assertEquals(Arrays.asList(Arrays.asList("users")), tablesSeen);

        cache.invalidate(Arrays.asList("users"));
        assertEquals(Arrays.asList("users"), invalidated);
        assertTrue(store.isEmpty());
    }

    @Test
    public void defaultsToTheInternalCacheWhenNothingIsRegistered() throws Exception {
        QueryCache cache = QueryCache.from(c -> c.ttl(Duration.ofMinutes(1)).maxEntries(5));
        AtomicInteger loads = new AtomicInteger();
        Selector s = new Selector().select("users", "id");
        cache.select(s, String.class, 0, () -> Arrays.asList("r" + loads.incrementAndGet()));
        cache.select(s, String.class, 0, () -> Arrays.asList("r" + loads.incrementAndGet()));
        assertEquals(1, loads.get());
    }

    @Test
    public void invalidSettingsAreRejectedEarly() {
        try { // a provider and functions at once
            QueryCache.from(c -> c.provider(new InMemoryCache(1)).get(k -> null));
            fail();
        } catch (IllegalStateException e) {
            assertTrue(e.getMessage().contains("either"));
        }
        try { // functions missing
            QueryCache.from(c -> c.get(k -> null).put((k, v, t, tables) -> { }));
            fail();
        } catch (IllegalStateException e) {
            assertTrue(e.getMessage().contains("invalidate"));
        }
        try {
            QueryCache.from(c -> c.ttl(Duration.ZERO));
            fail();
        } catch (IllegalArgumentException expected) {
        }
    }

    @Test
    public void clearIsOptionalInTheCallbackStyle() throws Exception {
        QueryCache without = QueryCache.from(c -> c.get(k -> null).put((k, v, t, tables) -> { }).invalidate(t -> { }));
        try {
            without.clear();
            fail();
        } catch (UnsupportedOperationException e) {
            assertTrue(e.getMessage().contains("clear"));
        }
        final AtomicInteger cleared = new AtomicInteger();
        QueryCache with = QueryCache.from(c -> c.get(k -> null).put((k, v, t, tables) -> { })
                .invalidate(t -> { }).clear(cleared::incrementAndGet));
        with.clear();
        assertEquals(1, cleared.get());
    }
}
