package com.example.bulkimport.service;

import com.example.bulkimport.config.ImportConfiguration;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.postgresql.copy.CopyManager;
import org.postgresql.core.BaseConnection;
import org.springframework.stereotype.Service;

import javax.sql.DataSource;
import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;

@Service
@RequiredArgsConstructor
@Slf4j
public class PostgresCopyService {

    private final DataSource dataSource;
    private final ImportConfiguration config;

    // Columns for COPY (excluding id which is auto-generated)
    private static final String COPY_COLUMNS =
        "code, name, sku, category, subcategory, brand, supplier, status, " +
        "description, notes, specifications, " +
        "price, quantity, weight, rating, view_count, " +
        "created_at, updated_at, last_order_date, expiration_date, " +
        "active, featured, in_stock, taxable";

    /**
     * COPY inserts directly to the products table.
     *
     * @param csvFilePath path to the CSV file with new products
     * @return number of rows copied
     */
    public long copyInsertsToTable(Path csvFilePath) {
        String copySql = String.format(
            "COPY products (%s) FROM STDIN WITH (FORMAT csv, HEADER true, NULL '')",
            COPY_COLUMNS
        );

        log.info("Starting COPY inserts from: {}", csvFilePath);
        return executeCopyIn(csvFilePath, copySql);
    }

    /**
     * COPY updates via staging table then merge.
     *
     * @param csvFilePath path to the CSV file with updated products
     * @return number of rows copied to staging
     */
    public long copyUpdatesViaStagingTable(Path csvFilePath) {
        String stagingTable = config.getStagingTable();

        try (Connection conn = dataSource.getConnection()) {
            conn.setAutoCommit(false);

            try (Statement stmt = conn.createStatement()) {
                // Step 1: Create unlogged staging table
                log.debug("Creating staging table: {}", stagingTable);
                stmt.execute(String.format(
                    "CREATE UNLOGGED TABLE IF NOT EXISTS %s (LIKE products INCLUDING DEFAULTS)",
                    stagingTable
                ));
                stmt.execute(String.format("TRUNCATE TABLE %s", stagingTable));

                // Step 2: COPY to staging table
                log.debug("COPY to staging table");
                String copySql = String.format(
                    "COPY %s (%s) FROM STDIN WITH (FORMAT csv, HEADER true, NULL '')",
                    stagingTable, COPY_COLUMNS
                );
                long rowsCopied = executeCopyInWithConnection(conn, csvFilePath, copySql);
                log.info("Copied {} rows to staging table", rowsCopied);

                // Step 3: UPDATE from staging table
                log.debug("Merging staging data to products table");
                String updateSql = buildMergeUpdateSql(stagingTable);
                int rowsUpdated = stmt.executeUpdate(updateSql);
                log.info("Updated {} rows from staging table", rowsUpdated);

                // Step 4: Truncate staging (keep table for next run)
                stmt.execute(String.format("TRUNCATE TABLE %s", stagingTable));

                conn.commit();
                return rowsCopied;

            } catch (Exception e) {
                conn.rollback();
                throw new RuntimeException("Failed to copy updates via staging", e);
            }
        } catch (SQLException e) {
            throw new RuntimeException("Database connection error", e);
        }
    }

    private String buildMergeUpdateSql(String stagingTable) {
        return String.format("""
            UPDATE products p SET
                name = s.name,
                sku = s.sku,
                category = s.category,
                subcategory = s.subcategory,
                brand = s.brand,
                supplier = s.supplier,
                status = s.status,
                description = s.description,
                notes = s.notes,
                specifications = s.specifications,
                price = s.price,
                quantity = s.quantity,
                weight = s.weight,
                rating = s.rating,
                view_count = s.view_count,
                created_at = s.created_at,
                updated_at = s.updated_at,
                last_order_date = s.last_order_date,
                expiration_date = s.expiration_date,
                active = s.active,
                featured = s.featured,
                in_stock = s.in_stock,
                taxable = s.taxable
            FROM %s s
            WHERE p.code = s.code
            """, stagingTable);
    }

    private long executeCopyIn(Path csvFilePath, String copySql) {
        try (Connection conn = dataSource.getConnection()) {
            return executeCopyInWithConnection(conn, csvFilePath, copySql);
        } catch (SQLException e) {
            throw new RuntimeException("Failed to execute COPY", e);
        }
    }

    private long executeCopyInWithConnection(Connection conn, Path csvFilePath, String copySql) {
        try {
            // Unwrap to get PostgreSQL base connection
            BaseConnection pgConn = conn.unwrap(BaseConnection.class);
            CopyManager copyManager = new CopyManager(pgConn);

            log.debug("Executing COPY: {}", copySql);

            try (Reader reader = Files.newBufferedReader(csvFilePath, StandardCharsets.UTF_8)) {
                long rowsCopied = copyManager.copyIn(copySql, reader);
                log.info("COPY completed: {} rows", rowsCopied);
                return rowsCopied;
            }
        } catch (SQLException | IOException e) {
            throw new RuntimeException("COPY operation failed", e);
        }
    }
}
