package dao;

import io.github.str4ng3r.*;

import java.sql.Timestamp;

/** Same table as {@link MigProduct} with one extra column. */
@Entity(name = "mig_products")
public class MigProductV2 {
    @Id
    Integer id;
    @Column
    String name;
    @Column
    Double price;
    @CreatedAt
    Timestamp createdAt;
}
