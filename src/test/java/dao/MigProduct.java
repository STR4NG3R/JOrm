package dao;

import io.github.str4ng3r.*;

import java.sql.Timestamp;

/** First version of the migration test table. */
@Entity(name = "mig_products")
public class MigProduct {
    @Id
    Integer id;
    @Column
    String name;
    @CreatedAt
    Timestamp createdAt;
}
