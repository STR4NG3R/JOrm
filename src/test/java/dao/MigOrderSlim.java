package dao;

import io.github.str4ng3r.*;

/** Same table after the refactor: {@code status} is gone. */
@Entity(name = "mig_orders")
public class MigOrderSlim {
    @Id
    Integer id;
    @Column
    String name;

    public Integer getId() {
        return id;
    }

    public String getName() {
        return name;
    }
}
