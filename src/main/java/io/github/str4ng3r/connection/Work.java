package io.github.str4ng3r.connection;

/** Database work that produces a result. */
@FunctionalInterface
public interface Work<R> {
    R apply(Session session) throws Exception;
}
