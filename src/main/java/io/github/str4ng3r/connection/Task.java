package io.github.str4ng3r.connection;

/** Work done inside {@link Jorm#inTransaction}, with no result. */
@FunctionalInterface
public interface Task {
    void run(Transaction tx) throws Exception;
}
