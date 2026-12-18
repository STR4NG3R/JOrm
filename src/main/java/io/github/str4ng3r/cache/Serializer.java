package io.github.str4ng3r.cache;

/** Turns cached rows into bytes and back, for caches that live outside the JVM (Redis). */
public interface Serializer {
    byte[] serialize(Object value) throws Exception;

    Object deserialize(byte[] bytes) throws Exception;
}
