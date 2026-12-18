package io.github.str4ng3r.connection;

/** Work done inside {@link Jorm#transaction} that produces a result. */
@FunctionalInterface
public interface Work<R> {
    R apply(Transaction tx) throws Exception;
}
