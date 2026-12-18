package common;

import dao.MigOrder;
import dao.MigOrderArchive;
import dao.MigOrderSlim;
import io.github.str4ng3r.common.Delete;
import io.github.str4ng3r.common.Insert;
import io.github.str4ng3r.common.Order;
import io.github.str4ng3r.common.Selector;
import io.github.str4ng3r.common.SqlParameter;
import io.github.str4ng3r.common.Update;
import io.github.str4ng3r.migration.Migration;
import io.github.str4ng3r.migration.MigrationContext;
import io.github.str4ng3r.migration.MigrationGenerator;
import io.github.str4ng3r.sql.Runner;

import java.sql.Connection;
import java.util.List;

/**
 * Hand-written table refactor done with the query builders:
 *
 * <ol>
 *   <li>{@code up}: create the archive table, copy the inactive orders into it, delete them from
 *       the original table, and only then drop the now useless {@code status} column.</li>
 *   <li>{@code down}: add {@code status} back, move the archived rows home (keeping their ids)
 *       and drop the archive table.</li>
 * </ol>
 *
 * The row count is checked before dropping anything, so a mismatch rolls the whole migration back.
 */
public class ArchiveInactiveOrders1800000000010 implements Migration {

    @Override
    public void up(MigrationContext ctx) throws Exception {
        Connection c = ctx.getConnection();

        // 1. destination table, generated from its entity
        for (String sql : MigrationGenerator.diff(c, MigOrderArchive.class).getUp()) ctx.execute(sql);

        // 2. copy
        List<MigOrderSlim> inactive = new Runner<MigOrderSlim>(c).select(
                new Selector()
                        .select("mig_orders", "id", "name")
                        .where("status = :status", p -> p.put("status", "inactive"))
                        .orderBy("id", Order.ASC),
                MigOrderSlim.class);
        Runner<MigOrderArchive> archive = new Runner<>(c);
        for (MigOrderSlim row : inactive)
            archive.insert(MigOrderArchive.class, new MigOrderArchive(row.getId(), row.getName()));

        // 3. delete from the original, verifying nothing else was touched
        int deleted = new Runner<MigOrderSlim>(c).delete(
                new Delete().from("mig_orders").where("status = :status", p -> p.put("status", "inactive")),
                true);
        if (deleted != inactive.size())
            throw new IllegalStateException("Copied " + inactive.size() + " rows but deleted " + deleted);

        // 4. nothing needs the column anymore
        ctx.execute("ALTER TABLE mig_orders DROP COLUMN status");
    }

    @Override
    public void down(MigrationContext ctx) throws Exception {
        Connection c = ctx.getConnection();

        ctx.execute("ALTER TABLE mig_orders ADD status VARCHAR(255)");
        // rows that stayed in the table were the active ones
        SqlParameter markActive = new Update().from("mig_orders")
                .setColumnsValuesToUpdate(v -> v.put("status", "active"))
                .where("status IS NULL", p -> {
                })
                .getSqlAndParameters();
        ctx.execute(markActive.getSql(), markActive.getListParameters().toArray());

        List<MigOrderArchive> archived = new Runner<MigOrderArchive>(c).select(
                new Selector().select("mig_orders_archive", "orderId", "name").orderBy("orderId", Order.ASC),
                MigOrderArchive.class);
        for (MigOrderArchive row : archived) {
            String sql = new Insert("MigOrder").setTable("mig_orders")
                    .setColumns("id", "name", "status")
                    .setValues(row.getOrderId(), row.getName(), "inactive")
                    .getSql();
            ctx.execute(sql, row.getOrderId(), row.getName(), "inactive");
        }

        ctx.execute("DROP TABLE mig_orders_archive");
    }
}
