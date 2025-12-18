package com.example.bulkimport.service;

import com.example.bulkimport.config.ImportConfiguration;
import com.example.bulkimport.dto.ImportResult;
import com.example.bulkimport.dto.ProductDto;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Bulk import service with TRUE end-to-end streaming.
 *
 * Memory usage is constant regardless of file size - only one batch
 * of products is held in memory at any time (configurable batch size).
 *
 * Pipeline:
 * 1. Open COPY sessions to PostgreSQL (inserts + updates via staging)
 * 2. Stream JSON and parse products in batches
 * 3. Validate each batch against database
 * 4. Stream inserts/updates immediately to PostgreSQL
 * 5. Clear batch from memory
 * 6. Repeat until EOF
 * 7. Complete sessions (execute UPDATE for staging)
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class StreamingBulkImportService {

    private final ImportConfiguration config;
    private final JsonStreamParser jsonStreamParser;
    private final ValidationService validationService;
    private final StreamingCopyService streamingCopyService;

    /**
     * Import products from a JSON file using true end-to-end streaming.
     * Memory usage stays constant regardless of file size.
     *
     * @param jsonFilePath path to JSON file containing array of products
     * @return import statistics
     */
    public ImportResult importJsonFile(Path jsonFilePath) throws IOException {
        log.info("Starting TRUE STREAMING bulk import from: {}", jsonFilePath);
        log.info("Batch size: {} (memory usage stays constant)", config.getValidationBatchSize());
        long startTime = System.currentTimeMillis();

        // Warm up database cache
        validationService.warmUpCache();

        ImportResult result = new ImportResult();

        try (
            // Open streaming sessions - these stay open throughout the import
            StreamingCopyService.InsertSession insertSession = streamingCopyService.openInsertSession();
            StreamingCopyService.UpdateSession updateSession = streamingCopyService.openUpdateSession()
        ) {
            // Phase 1-2: Stream JSON, validate in batches, stream to PostgreSQL
            long phaseStart = System.currentTimeMillis();
            processJsonWithStreaming(jsonFilePath, insertSession, updateSession, result);
            long phaseEnd = System.currentTimeMillis();
            result.setParseTimeMs(phaseEnd - phaseStart);
            log.info("Phase 1-2 (Parse/Validate/Stream): {} ms", result.getParseTimeMs());

            // Phase 3: Complete insert session
            long copyInsertStart = System.currentTimeMillis();
            long insertCount = insertSession.complete();
            long copyInsertEnd = System.currentTimeMillis();
            result.setCopyInsertTimeMs(copyInsertEnd - copyInsertStart);
            log.info("Phase 3 (Complete inserts): {} ms, {} rows finalized",
                    result.getCopyInsertTimeMs(), insertCount);

            // Phase 4: Complete update session (executes UPDATE...FROM staging)
            long copyUpdateStart = System.currentTimeMillis();
            long updateCount = updateSession.complete();
            long copyUpdateEnd = System.currentTimeMillis();
            result.setCopyUpdateTimeMs(copyUpdateEnd - copyUpdateStart);
            log.info("Phase 4 (Complete updates via staging): {} ms, {} rows updated",
                    result.getCopyUpdateTimeMs(), updateCount);

        } catch (SQLException e) {
            throw new RuntimeException("Database error during streaming import", e);
        }

        // Calculate final statistics
        long totalTime = System.currentTimeMillis() - startTime;
        result.setTotalTimeMs(totalTime);
        long totalRecords = result.getTotalRecords();
        result.setThroughput(totalRecords * 1000.0 / totalTime);

        log.info("TRUE STREAMING import completed: {} inserts, {} updates, {} skipped in {} ms ({} records/sec)",
                result.getInsertCount(), result.getUpdateCount(), result.getSkipCount(),
                totalTime, String.format("%.2f", result.getThroughput()));

        return result;
    }

    private void processJsonWithStreaming(
            Path jsonFilePath,
            StreamingCopyService.InsertSession insertSession,
            StreamingCopyService.UpdateSession updateSession,
            ImportResult result) throws IOException {

        List<ProductDto> batch = new ArrayList<>(config.getValidationBatchSize());
        final long[] batchCount = {0};
        final long[] startTime = {System.currentTimeMillis()};

        jsonStreamParser.streamProducts(jsonFilePath, productDto -> {
            batch.add(productDto);

            if (batch.size() >= config.getValidationBatchSize()) {
                try {
                    processBatchAndStream(batch, insertSession, updateSession, result);
                } catch (SQLException e) {
                    throw new RuntimeException("Error streaming batch to PostgreSQL", e);
                }
                batch.clear();
                batchCount[0]++;

                // Log progress every 20 batches
                if (batchCount[0] % 20 == 0) {
                    long totalRecords = result.getInsertCount() + result.getUpdateCount() + result.getSkipCount();
                    long elapsed = System.currentTimeMillis() - startTime[0];
                    log.info("Progress: {} batches, {} records processed, {} ms elapsed " +
                             "(inserts: {}, updates: {}, skipped: {})",
                            String.format("%,d", batchCount[0]),
                            String.format("%,d", totalRecords),
                            String.format("%,d", elapsed),
                            String.format("%,d", result.getInsertCount()),
                            String.format("%,d", result.getUpdateCount()),
                            String.format("%,d", result.getSkipCount()));
                }
            }
        });

        // Process remaining records
        if (!batch.isEmpty()) {
            try {
                processBatchAndStream(batch, insertSession, updateSession, result);
            } catch (SQLException e) {
                throw new RuntimeException("Error streaming final batch to PostgreSQL", e);
            }
        }

        log.info("Streaming complete - Total: {} inserts streamed, {} updates staged, {} skipped",
                result.getInsertCount(), result.getUpdateCount(), result.getSkipCount());
    }

    private void processBatchAndStream(
            List<ProductDto> batch,
            StreamingCopyService.InsertSession insertSession,
            StreamingCopyService.UpdateSession updateSession,
            ImportResult result) throws SQLException {

        // Get codes for validation lookup
        List<String> codes = batch.stream()
                .map(ProductDto::getCode)
                .toList();

        // Query database for existing products
        Map<String, ProductDto> existingProducts = validationService.findExistingByCodes(codes);

        // Classify into inserts and updates for this batch only
        List<ProductDto> batchInserts = new ArrayList<>();
        List<ProductDto> batchUpdates = new ArrayList<>();

        for (ProductDto dto : batch) {
            ProductDto existing = existingProducts.get(dto.getCode());

            if (existing == null) {
                batchInserts.add(dto);
                result.incrementInsertCount();
            } else if (dto.hasChangesFrom(existing)) {
                batchUpdates.add(dto);
                result.incrementUpdateCount();
            } else {
                result.incrementSkipCount();
            }
        }

        // Stream inserts immediately to products table
        if (!batchInserts.isEmpty()) {
            insertSession.writeBatch(batchInserts);
        }

        // Stream updates immediately to staging table
        if (!batchUpdates.isEmpty()) {
            updateSession.writeBatch(batchUpdates);
        }

        // Batch lists go out of scope and are eligible for GC
    }
}
