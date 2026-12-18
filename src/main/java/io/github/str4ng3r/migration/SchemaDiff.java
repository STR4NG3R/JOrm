package io.github.str4ng3r.migration;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** The SQL needed to bring the database in line with the entities, and how to undo it. */
public class SchemaDiff {
    private final List<String> up = new ArrayList<>();
    private final List<String> down = new ArrayList<>();

    void add(String upSql, String downSql) {
        up.add(upSql);
        down.add(0, downSql); // undo in reverse order
    }

    public List<String> getUp() {
        return Collections.unmodifiableList(up);
    }

    public List<String> getDown() {
        return Collections.unmodifiableList(down);
    }

    public boolean isEmpty() {
        return up.isEmpty();
    }
}
