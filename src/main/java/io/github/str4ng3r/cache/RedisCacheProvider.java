package io.github.str4ng3r.cache;

import redis.clients.jedis.Jedis;
import redis.clients.jedis.JedisPool;
import redis.clients.jedis.params.ScanParams;
import redis.clients.jedis.resps.ScanResult;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Set;

/**
 * Redis as the cache, through Jedis. Jedis is an optional dependency: add
 * {@code redis.clients:jedis} to your project.
 *
 * <pre>
 * JedisPool pool = new JedisPool("localhost", 6379);
 * jorm.setCache(cache -&gt; cache.provider(new RedisCacheProvider(pool)));
 * </pre>
 *
 * Each entry is a key with a TTL. For every table the query read there is also a Redis set
 * ({@code prefix + "table:" + name}) listing the keys, which is what lets a write drop exactly the
 * affected queries. All keys start with {@code prefix} (default {@code "jorm:"}).
 */
public final class RedisCacheProvider implements CacheProvider {

    private final JedisPool pool;
    private final Serializer serializer;
    private final String prefix;

    public RedisCacheProvider(JedisPool pool) {
        this(pool, new JavaSerializer(), "jorm:");
    }

    public RedisCacheProvider(JedisPool pool, Serializer serializer, String prefix) {
        this.pool = pool;
        this.serializer = serializer;
        this.prefix = prefix;
    }

    @Override
    public Object get(String key) throws Exception {
        try (Jedis jedis = pool.getResource()) {
            byte[] bytes = jedis.get(entryKey(key));
            return bytes == null ? null : serializer.deserialize(bytes);
        }
    }

    @Override
    public void put(String key, Object value, long ttlMs, Collection<String> tables) throws Exception {
        byte[] bytes = serializer.serialize(value);
        byte[] entry = entryKey(key);
        try (Jedis jedis = pool.getResource()) {
            jedis.psetex(entry, ttlMs, bytes);
            for (String table : tables) {
                byte[] set = tableKey(table);
                jedis.sadd(set, entry);
                // the index must outlive the entries it lists
                if (jedis.pttl(set) < ttlMs) jedis.pexpire(set, ttlMs);
            }
        }
    }

    @Override
    public void invalidate(String table) {
        byte[] set = tableKey(table);
        try (Jedis jedis = pool.getResource()) {
            Set<byte[]> keys = jedis.smembers(set);
            if (!keys.isEmpty()) jedis.del(keys.toArray(new byte[0][]));
            jedis.del(set);
        }
    }

    @Override
    public void clear() {
        try (Jedis jedis = pool.getResource()) {
            ScanParams params = new ScanParams().match((prefix + "*").getBytes(StandardCharsets.UTF_8)).count(500);
            byte[] cursor = ScanParams.SCAN_POINTER_START_BINARY;
            do {
                ScanResult<byte[]> page = jedis.scan(cursor, params);
                List<byte[]> keys = page.getResult();
                if (!keys.isEmpty()) jedis.del(new ArrayList<>(keys).toArray(new byte[0][]));
                cursor = page.getCursorAsBytes();
            } while (!java.util.Arrays.equals(cursor, ScanParams.SCAN_POINTER_START_BINARY));
        }
    }

    private byte[] entryKey(String key) {
        return (prefix + "q:" + key).getBytes(StandardCharsets.UTF_8);
    }

    private byte[] tableKey(String table) {
        return (prefix + "table:" + table.toLowerCase()).getBytes(StandardCharsets.UTF_8);
    }
}
