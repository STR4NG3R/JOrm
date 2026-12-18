package dao;

import io.github.str4ng3r.*;

/** Result of processing one batch of sales. */
@Entity(name = "sales_summary")
public class SalesSummaryDao {
    @Id
    Integer id;
    @Column
    String batch;
    @Column
    Double average;
    @Column
    Integer salesCount;

    public SalesSummaryDao() {
    }

    public SalesSummaryDao(String batch, Double average, Integer salesCount) {
        this.batch = batch;
        this.average = average;
        this.salesCount = salesCount;
    }

    public String getBatch() {
        return batch;
    }

    public Double getAverage() {
        return average;
    }

    public Integer getSalesCount() {
        return salesCount;
    }
}
