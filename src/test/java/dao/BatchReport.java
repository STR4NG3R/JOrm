package dao;

import java.util.List;

/** A payload made of several queries. Not an entity: a plain object. */
public class BatchReport {
    private final String batch;
    private final SalesSummaryDao summary;   // null until the batch has been processed
    private final List<SaleDao> sales;
    private final int batchesWaiting;

    public BatchReport(String batch, SalesSummaryDao summary, List<SaleDao> sales, int batchesWaiting) {
        this.batch = batch;
        this.summary = summary;
        this.sales = sales;
        this.batchesWaiting = batchesWaiting;
    }

    public String getBatch() {
        return batch;
    }

    public SalesSummaryDao getSummary() {
        return summary;
    }

    public List<SaleDao> getSales() {
        return sales;
    }

    public int getBatchesWaiting() {
        return batchesWaiting;
    }
}
