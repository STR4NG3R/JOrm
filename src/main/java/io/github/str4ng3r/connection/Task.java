package io.github.str4ng3r.connection;

/** Database work with no result. */
@FunctionalInterface
public interface Task {
    void run(Session session) throws Exception;
}
