package com.example.bulkimport;

import com.example.bulkimport.dto.ImportResult;
import com.example.bulkimport.service.BulkImportService;
import com.example.bulkimport.service.StreamingBulkImportService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Performance tests for large file imports.
 *
 * These tests require pre-generated JSON files.
 * Run the Python scripts first:
 *   python scripts/generate-test-data.py -n 1000000 -o /tmp/products-1m.json
 *   python scripts/generate-update-data.py -n 1000000 --existing-count 1000000 -o /tmp/products-updates.json
 */
class LargeFileImportTest extends BaseIntegrationTest {

    private static final Logger log = LoggerFactory.getLogger(LargeFileImportTest.class);

    private static final String LARGE_FILE_PATH = "/tmp/products-1m.json";
    private static final String UPDATE_FILE_PATH = "/tmp/products-updates.json";

    @Autowired
    private BulkImportService bulkImportService;

    @Autowired
    private StreamingBulkImportService streamingBulkImportService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @BeforeEach
    void setUp() {
        jdbcTemplate.execute("TRUNCATE TABLE products RESTART IDENTITY");
    }

    @Test
    @DisplayName("Test 1: Import 1M new products and log performance statistics")
    void shouldImport1MNewProducts() throws IOException {
        Path jsonFile = Path.of(LARGE_FILE_PATH);

        if (!Files.exists(jsonFile)) {
            log.warn("=".repeat(80));
            log.warn("SKIPPING TEST: Large file not found at {}", LARGE_FILE_PATH);
            log.warn("Generate the file first by running:");
            log.warn("  python scripts/generate-test-data.py -n 1000000 -o {}", LARGE_FILE_PATH);
            log.warn("=".repeat(80));
            return;
        }

        log.info("=".repeat(80));
        log.info("TEST 1: IMPORT 1M NEW PRODUCTS");
        log.info("=".repeat(80));
        log.info("Input file: {} ({} MB)", jsonFile, Files.size(jsonFile) / (1024 * 1024));

        // When: Import the file
        ImportResult result = bulkImportService.importJsonFile(jsonFile);

        // Log detailed statistics
        logPerformanceStats(result, "1M NEW PRODUCTS");

        // Then: All products should be inserted
        assertThat(result.getInsertCount()).isEqualTo(1_000_000L);
        assertThat(result.getUpdateCount()).isEqualTo(0L);

        // Verify in database
        Long count = jdbcTemplate.queryForObject(
            "SELECT COUNT(*) FROM products", Long.class);
        assertThat(count).isEqualTo(1_000_000L);
    }

    @Test
    @DisplayName("Test 2: Import 1M products with 500K updates and 500K new")
    void shouldImportMixedUpdatesAndInserts() throws IOException {
        Path initialFile = Path.of(LARGE_FILE_PATH);
        Path updateFile = Path.of(UPDATE_FILE_PATH);

        if (!Files.exists(initialFile)) {
            log.warn("=".repeat(80));
            log.warn("SKIPPING TEST: Initial file not found at {}", LARGE_FILE_PATH);
            log.warn("Generate the file first by running:");
            log.warn("  python scripts/generate-test-data.py -n 1000000 -o {}", LARGE_FILE_PATH);
            log.warn("=".repeat(80));
            return;
        }

        if (!Files.exists(updateFile)) {
            log.warn("=".repeat(80));
            log.warn("SKIPPING TEST: Update file not found at {}", UPDATE_FILE_PATH);
            log.warn("Generate the file first by running:");
            log.warn("  python scripts/generate-update-data.py -n 1000000 --existing-count 1000000 -o {}", UPDATE_FILE_PATH);
            log.warn("=".repeat(80));
            return;
        }

        // Phase 1: Initial import
        log.info("=".repeat(80));
        log.info("TEST 2 - PHASE 1: INITIAL IMPORT (1M PRODUCTS)");
        log.info("=".repeat(80));

        ImportResult initialResult = bulkImportService.importJsonFile(initialFile);
        logPerformanceStats(initialResult, "INITIAL 1M IMPORT");

        // Verify initial import
        Long initialCount = jdbcTemplate.queryForObject(
            "SELECT COUNT(*) FROM products", Long.class);
        assertThat(initialCount).isEqualTo(1_000_000L);

        // Phase 2: Import with updates
        log.info("=".repeat(80));
        log.info("TEST 2 - PHASE 2: MIXED IMPORT (500K UPDATES + 500K NEW)");
        log.info("=".repeat(80));
        log.info("Input file: {} ({} MB)", updateFile, Files.size(updateFile) / (1024 * 1024));

        ImportResult updateResult = bulkImportService.importJsonFile(updateFile);
        logPerformanceStats(updateResult, "500K UPDATES + 500K NEW");

        // Then: Should have approximately 500k updates and 500k inserts
        assertThat(updateResult.getUpdateCount()).isBetween(400_000L, 600_000L);
        assertThat(updateResult.getInsertCount()).isBetween(400_000L, 600_000L);

        // Verify total count
        Long finalCount = jdbcTemplate.queryForObject(
            "SELECT COUNT(*) FROM products", Long.class);
        assertThat(finalCount).isEqualTo(1_500_000L);
    }

    @Test
    @DisplayName("Test 3: STREAMING - Import 1M new products (no file I/O)")
    void shouldImport1MNewProductsStreaming() throws IOException {
        Path jsonFile = Path.of(LARGE_FILE_PATH);

        if (!Files.exists(jsonFile)) {
            log.warn("=".repeat(80));
            log.warn("SKIPPING TEST: Large file not found at {}", LARGE_FILE_PATH);
            log.warn("=".repeat(80));
            return;
        }

        log.info("=".repeat(80));
        log.info("TEST 3: STREAMING - IMPORT 1M NEW PRODUCTS (NO FILE I/O)");
        log.info("=".repeat(80));
        log.info("Input file: {} ({} MB)", jsonFile, Files.size(jsonFile) / (1024 * 1024));

        // When: Import using streaming approach
        ImportResult result = streamingBulkImportService.importJsonFile(jsonFile);

        // Log detailed statistics
        logPerformanceStats(result, "STREAMING 1M NEW PRODUCTS");

        // Then: All products should be inserted
        assertThat(result.getInsertCount()).isEqualTo(1_000_000L);
        assertThat(result.getUpdateCount()).isEqualTo(0L);

        // Verify in database
        Long count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM products", Long.class);
        assertThat(count).isEqualTo(1_000_000L);
    }

    @Test
    @DisplayName("Test 4: STREAMING - Import 1M products with 500K updates and 500K new (no file I/O)")
    void shouldImportMixedUpdatesAndInsertsStreaming() throws IOException {
        Path initialFile = Path.of(LARGE_FILE_PATH);
        Path updateFile = Path.of(UPDATE_FILE_PATH);

        if (!Files.exists(initialFile) || !Files.exists(updateFile)) {
            log.warn("=".repeat(80));
            log.warn("SKIPPING TEST: Required files not found");
            log.warn("=".repeat(80));
            return;
        }

        // Phase 1: Initial import using streaming
        log.info("=".repeat(80));
        log.info("TEST 4 - PHASE 1: STREAMING INITIAL IMPORT (1M PRODUCTS)");
        log.info("=".repeat(80));

        ImportResult initialResult = streamingBulkImportService.importJsonFile(initialFile);
        logPerformanceStats(initialResult, "STREAMING INITIAL 1M IMPORT");

        // Verify initial import
        Long initialCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM products", Long.class);
        assertThat(initialCount).isEqualTo(1_000_000L);

        // Phase 2: Import with updates using streaming
        log.info("=".repeat(80));
        log.info("TEST 4 - PHASE 2: STREAMING MIXED IMPORT (500K UPDATES + 500K NEW)");
        log.info("=".repeat(80));
        log.info("Input file: {} ({} MB)", updateFile, Files.size(updateFile) / (1024 * 1024));

        ImportResult updateResult = streamingBulkImportService.importJsonFile(updateFile);
        logPerformanceStats(updateResult, "STREAMING 500K UPDATES + 500K NEW");

        // Then: Should have approximately 500k updates and 500k inserts
        assertThat(updateResult.getUpdateCount()).isBetween(400_000L, 600_000L);
        assertThat(updateResult.getInsertCount()).isBetween(400_000L, 600_000L);

        // Verify total count
        Long finalCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM products", Long.class);
        assertThat(finalCount).isEqualTo(1_500_000L);
    }

    private void logPerformanceStats(ImportResult result, String testName) {
        log.info("");
        log.info("=".repeat(80));
        log.info("PERFORMANCE STATISTICS: {}", testName);
        log.info("=".repeat(80));
        log.info("");
        log.info("RECORD COUNTS:");
        log.info("  Total Records Processed: {}", String.format("%,15d", result.getTotalRecords()));
        log.info("  Inserts:                 {}", String.format("%,15d", result.getInsertCount()));
        log.info("  Updates:                 {}", String.format("%,15d", result.getUpdateCount()));
        log.info("  Skipped (unchanged):     {}", String.format("%,15d", result.getSkipCount()));
        log.info("");
        log.info("TIMING BREAKDOWN:");
        log.info("  Parse + Validate:        {} ms", String.format("%,15d", result.getParseTimeMs()));
        log.info("  COPY/Stream Inserts:     {} ms", String.format("%,15d", result.getCopyInsertTimeMs()));
        log.info("  COPY/Stream Updates:     {} ms", String.format("%,15d", result.getCopyUpdateTimeMs()));
        log.info("  " + "-".repeat(40));
        log.info("  TOTAL TIME:              {} ms", String.format("%,15d", result.getTotalTimeMs()));
        log.info("");
        log.info("THROUGHPUT:");
        log.info("  Records per second:      {}", String.format("%,15.2f", result.getThroughput()));
        double timePerK = result.getTotalRecords() > 0 ? result.getTotalTimeMs() * 1000.0 / result.getTotalRecords() : 0;
        log.info("  Time per 1K records:     {} ms", String.format("%,15.2f", timePerK));
        log.info("");
        log.info("=".repeat(80));
    }
}
