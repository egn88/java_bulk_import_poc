package com.example.bulkimport.service;

import com.example.bulkimport.config.ImportConfiguration;
import com.example.bulkimport.dto.ProductDto;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.postgresql.copy.CopyIn;
import org.postgresql.copy.CopyManager;
import org.postgresql.core.BaseConnection;
import org.springframework.stereotype.Service;

import javax.sql.DataSource;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;

/**
 * Streaming COPY service that bypasses file I/O entirely.
 * Supports both batch-at-once and true incremental streaming modes.
 *
 * The session-based API (openInsertSession/openUpdateSession) provides
 * constant memory usage by streaming each batch immediately to PostgreSQL.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class StreamingCopyService {

    private final DataSource dataSource;
    private final ImportConfiguration config;

    private static final DateTimeFormatter TIMESTAMP_FORMATTER =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final DateTimeFormatter DATE_FORMATTER =
            DateTimeFormatter.ofPattern("yyyy-MM-dd");

    private static final String COPY_COLUMNS =
            "code, name, sku, category, subcategory, brand, supplier, status, " +
            "description, notes, specifications, " +
            "price, quantity, weight, rating, view_count, " +
            "created_at, updated_at, last_order_date, expiration_date, " +
            "active, featured, in_stock, taxable";

    private static final String CSV_HEADER_LINE =
            "code,name,sku,category,subcategory,brand,supplier,status," +
            "description,notes,specifications," +
            "price,quantity,weight,rating,view_count," +
            "created_at,updated_at,last_order_date,expiration_date," +
            "active,featured,in_stock,taxable\n";

    // ========================================================================
    // Session-based API for true streaming (constant memory)
    // ========================================================================

    /**
     * Opens an insert session for streaming batches directly to the products table.
     * Each batch is written immediately to PostgreSQL, keeping memory usage constant.
     *
     * Usage:
     * <pre>
     * try (InsertSession session = streamingCopyService.openInsertSession()) {
     *     session.writeBatch(batch1);
     *     session.writeBatch(batch2);
     *     long rowCount = session.complete();
     * }
     * </pre>
     */
    public InsertSession openInsertSession() throws SQLException {
        return new InsertSession(dataSource.getConnection());
    }

    /**
     * Opens an update session for streaming batches to a staging table.
     * On complete(), executes UPDATE...FROM to merge changes.
     *
     * Usage:
     * <pre>
     * try (UpdateSession session = streamingCopyService.openUpdateSession()) {
     *     session.writeBatch(batch1);
     *     session.writeBatch(batch2);
     *     long rowCount = session.complete();
     * }
     * </pre>
     */
    public UpdateSession openUpdateSession() throws SQLException {
        return new UpdateSession(dataSource.getConnection(), config.getStagingTable());
    }

    /**
     * Session for streaming inserts directly to the products table.
     */
    public class InsertSession implements AutoCloseable {
        private final Connection connection;
        private final CopyIn copyIn;
        private long rowCount = 0;
        private boolean headerWritten = false;
        private boolean completed = false;

        InsertSession(Connection conn) throws SQLException {
            this.connection = conn;
            try {
                BaseConnection pgConn = conn.unwrap(BaseConnection.class);
                CopyManager copyManager = new CopyManager(pgConn);
                String copySql = String.format(
                        "COPY products (%s) FROM STDIN WITH (FORMAT csv, HEADER true, NULL '')",
                        COPY_COLUMNS
                );
                this.copyIn = copyManager.copyIn(copySql);
                log.debug("Insert session opened");
            } catch (SQLException e) {
                conn.close();
                throw e;
            }
        }

        /**
         * Writes a batch of products to the COPY stream.
         * Memory is released after each batch.
         */
        public void writeBatch(List<ProductDto> batch) throws SQLException {
            if (completed) {
                throw new IllegalStateException("Session already completed");
            }
            if (batch.isEmpty()) {
                return;
            }

            StringBuilder sb = new StringBuilder();

            // Write header only once
            if (!headerWritten) {
                sb.append(CSV_HEADER_LINE);
                headerWritten = true;
            }

            // Write data rows
            for (ProductDto p : batch) {
                sb.append(toCsvRow(p)).append('\n');
                rowCount++;
            }

            byte[] data = sb.toString().getBytes(StandardCharsets.UTF_8);
            copyIn.writeToCopy(data, 0, data.length);
        }

        /**
         * Completes the COPY operation and returns the number of rows inserted.
         */
        public long complete() throws SQLException {
            if (completed) {
                return rowCount;
            }
            completed = true;

            // If no data was written, we still need to write the header for COPY to succeed
            if (!headerWritten) {
                byte[] header = CSV_HEADER_LINE.getBytes(StandardCharsets.UTF_8);
                copyIn.writeToCopy(header, 0, header.length);
            }

            long result = copyIn.endCopy();
            log.debug("Insert session completed: {} rows", result);
            return result;
        }

        public long getRowCount() {
            return rowCount;
        }

        @Override
        public void close() throws SQLException {
            try {
                if (!completed && copyIn.isActive()) {
                    copyIn.cancelCopy();
                }
            } finally {
                connection.close();
            }
        }
    }

    /**
     * Session for streaming updates via a staging table.
     * Uses lazy initialization - COPY stream only starts on first write.
     */
    public class UpdateSession implements AutoCloseable {
        private final Connection connection;
        private final String stagingTable;
        private CopyIn copyIn;  // Lazily initialized
        private long rowCount = 0;
        private boolean headerWritten = false;
        private boolean completed = false;
        private boolean copyStarted = false;

        UpdateSession(Connection conn, String stagingTable) throws SQLException {
            this.connection = conn;
            this.stagingTable = stagingTable;
            try {
                conn.setAutoCommit(false);

                // Create/truncate staging table (but don't start COPY yet)
                try (Statement stmt = conn.createStatement()) {
                    stmt.execute(String.format(
                            "CREATE UNLOGGED TABLE IF NOT EXISTS %s (LIKE products INCLUDING DEFAULTS)",
                            stagingTable
                    ));
                    stmt.execute(String.format("TRUNCATE TABLE %s", stagingTable));
                }
                log.debug("Update session opened with staging table: {}", stagingTable);
            } catch (SQLException e) {
                conn.close();
                throw e;
            }
        }

        /**
         * Lazily starts the COPY stream on first write.
         */
        private void ensureCopyStarted() throws SQLException {
            if (!copyStarted) {
                BaseConnection pgConn = connection.unwrap(BaseConnection.class);
                CopyManager copyManager = new CopyManager(pgConn);
                String copySql = String.format(
                        "COPY %s (%s) FROM STDIN WITH (FORMAT csv, HEADER true, NULL '')",
                        stagingTable, COPY_COLUMNS
                );
                this.copyIn = copyManager.copyIn(copySql);
                copyStarted = true;
                log.debug("COPY stream started for staging table");
            }
        }

        /**
         * Writes a batch of products to the staging table COPY stream.
         */
        public void writeBatch(List<ProductDto> batch) throws SQLException {
            if (completed) {
                throw new IllegalStateException("Session already completed");
            }
            if (batch.isEmpty()) {
                return;
            }

            // Start COPY on first actual write
            ensureCopyStarted();

            StringBuilder sb = new StringBuilder();

            if (!headerWritten) {
                sb.append(CSV_HEADER_LINE);
                headerWritten = true;
            }

            for (ProductDto p : batch) {
                sb.append(toCsvRow(p)).append('\n');
                rowCount++;
            }

            byte[] data = sb.toString().getBytes(StandardCharsets.UTF_8);
            copyIn.writeToCopy(data, 0, data.length);
        }

        /**
         * Completes the COPY, executes UPDATE from staging, and returns rows updated.
         */
        public long complete() throws SQLException {
            if (completed) {
                return rowCount;
            }
            completed = true;

            // If no data was written, no COPY was started - just commit and return
            if (!copyStarted) {
                log.debug("No updates to process, skipping UPDATE phase");
                connection.commit();
                return 0;
            }

            // Complete COPY to staging
            if (!headerWritten) {
                byte[] header = CSV_HEADER_LINE.getBytes(StandardCharsets.UTF_8);
                copyIn.writeToCopy(header, 0, header.length);
            }
            long copiedRows = copyIn.endCopy();
            log.debug("Copied {} rows to staging table", copiedRows);

            // Execute UPDATE from staging
            try (Statement stmt = connection.createStatement()) {
                String updateSql = buildMergeUpdateSql(stagingTable);
                int rowsUpdated = stmt.executeUpdate(updateSql);
                log.debug("Updated {} rows from staging table", rowsUpdated);

                // Truncate staging
                stmt.execute(String.format("TRUNCATE TABLE %s", stagingTable));

                connection.commit();
                return rowsUpdated;
            }
        }

        public long getRowCount() {
            return rowCount;
        }

        @Override
        public void close() throws SQLException {
            try {
                if (!completed) {
                    if (copyStarted && copyIn != null && copyIn.isActive()) {
                        copyIn.cancelCopy();
                    }
                    connection.rollback();
                }
            } finally {
                connection.close();
            }
        }
    }

    // ========================================================================
    // Helper methods
    // ========================================================================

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

    private String toCsvRow(ProductDto p) {
        StringBuilder sb = new StringBuilder();
        sb.append(escapeCsv(p.getCode())).append(',');
        sb.append(escapeCsv(p.getName())).append(',');
        sb.append(escapeCsv(p.getSku())).append(',');
        sb.append(escapeCsv(p.getCategory())).append(',');
        sb.append(escapeCsv(p.getSubcategory())).append(',');
        sb.append(escapeCsv(p.getBrand())).append(',');
        sb.append(escapeCsv(p.getSupplier())).append(',');
        sb.append(escapeCsv(p.getStatus())).append(',');
        sb.append(escapeCsv(p.getDescription())).append(',');
        sb.append(escapeCsv(p.getNotes())).append(',');
        sb.append(escapeCsv(p.getSpecifications())).append(',');
        sb.append(formatDecimal(p.getPrice())).append(',');
        sb.append(formatInteger(p.getQuantity())).append(',');
        sb.append(formatDecimal(p.getWeight())).append(',');
        sb.append(formatDecimal(p.getRating())).append(',');
        sb.append(formatLong(p.getViewCount())).append(',');
        sb.append(formatTimestamp(p.getCreatedAt())).append(',');
        sb.append(formatTimestamp(p.getUpdatedAt())).append(',');
        sb.append(formatDate(p.getLastOrderDate())).append(',');
        sb.append(formatDate(p.getExpirationDate())).append(',');
        sb.append(formatBoolean(p.getActive())).append(',');
        sb.append(formatBoolean(p.getFeatured())).append(',');
        sb.append(formatBoolean(p.getInStock())).append(',');
        sb.append(formatBoolean(p.getTaxable()));
        return sb.toString();
    }

    private String escapeCsv(String value) {
        if (value == null) {
            return "";
        }
        // If contains comma, quote, or newline, wrap in quotes and escape quotes
        if (value.contains(",") || value.contains("\"") || value.contains("\n") || value.contains("\r")) {
            return "\"" + value.replace("\"", "\"\"") + "\"";
        }
        return value;
    }

    private String formatDecimal(BigDecimal value) {
        return value == null ? "" : value.toPlainString();
    }

    private String formatInteger(Integer value) {
        return value == null ? "" : value.toString();
    }

    private String formatLong(Long value) {
        return value == null ? "" : value.toString();
    }

    private String formatTimestamp(LocalDateTime value) {
        return value == null ? "" : value.format(TIMESTAMP_FORMATTER);
    }

    private String formatDate(LocalDate value) {
        return value == null ? "" : value.format(DATE_FORMATTER);
    }

    private String formatBoolean(Boolean value) {
        return value == null ? "" : value.toString();
    }
}
