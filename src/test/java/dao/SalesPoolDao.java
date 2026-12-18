package dao;

import io.github.str4ng3r.*;

/** Batches waiting to be processed. A batch leaves the pool once its summary is saved. */
@Entity(name = "sales_pool")
public class SalesPoolDao {
    @Id
    Integer id;
    @Column
    String batch;

    public SalesPoolDao() {
    }

    public SalesPoolDao(String batch) {
        this.batch = batch;
    }

    public String getBatch() {
        return batch;
    }
}
