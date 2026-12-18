package io.github.str4ng3r.cache;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.NotSerializableException;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;

/**
 * Standard Java serialization: the entities you cache must implement {@code java.io.Serializable}.
 * For JSON or another format implement {@link Serializer} yourself.
 */
public final class JavaSerializer implements Serializer {

    @Override
    public byte[] serialize(Object value) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ObjectOutputStream out = new ObjectOutputStream(bytes)) {
            out.writeObject(value);
        } catch (NotSerializableException e) {
            throw new NotSerializableException(e.getMessage() + " (make the entity implement java.io.Serializable, "
                    + "or pass your own Serializer to RedisCacheProvider)");
        }
        return bytes.toByteArray();
    }

    @Override
    public Object deserialize(byte[] bytes) throws IOException, ClassNotFoundException {
        try (ObjectInputStream in = new ObjectInputStream(new ByteArrayInputStream(bytes))) {
            return in.readObject();
        }
    }
}
