package dao;

import io.github.str4ng3r.*;

/** One sale amount, tagged with the batch it belongs to. */
@Entity(name = "sale_amounts")
public class SaleDao {
    @Id
    Integer id;
    @Column
    String batch;
    @Column
    Double amount;

    public SaleDao() {
    }

    public SaleDao(String batch, Double amount) {
        this.batch = batch;
        this.amount = amount;
    }

    public Double getAmount() {
        return amount;
    }
}
