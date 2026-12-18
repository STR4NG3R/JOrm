package testmigrations;

import io.github.str4ng3r.migration.Migration;
import io.github.str4ng3r.migration.MigrationContext;

/** Discovered by package scanning in the tests. Portable DDL for the three databases. */
public class CreateMigThings1800000000100 implements Migration {
    @Override
    public void up(MigrationContext ctx) throws Exception {
        ctx.execute("CREATE TABLE mig_things (id INTEGER NOT NULL PRIMARY KEY)");
    }

    @Override
    public void down(MigrationContext ctx) throws Exception {
        ctx.execute("DROP TABLE mig_things");
    }
}
