package dao;

import io.github.str4ng3r.*;

/** Orders table before the refactor: has a {@code status} column. */
@Entity(name = "mig_orders")
public class MigOrder {
    @Id
    Integer id;
    @Column
    String name;
    @Column
    String status;

    public MigOrder() {
    }

    public MigOrder(String name, String status) {
        this.name = name;
        this.status = status;
    }

    public Integer getId() {
        return id;
    }

    public String getName() {
        return name;
    }

    public String getStatus() {
        return status;
    }
}
