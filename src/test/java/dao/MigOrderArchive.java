package dao;

import io.github.str4ng3r.*;

/** Destination of the rows moved out of {@code mig_orders}. */
@Entity(name = "mig_orders_archive")
public class MigOrderArchive {
    @Id
    Integer id;
    @Column
    Integer orderId;
    @Column
    String name;

    public MigOrderArchive() {
    }

    public MigOrderArchive(Integer orderId, String name) {
        this.orderId = orderId;
        this.name = name;
    }

    public Integer getOrderId() {
        return orderId;
    }

    public String getName() {
        return name;
    }
}
