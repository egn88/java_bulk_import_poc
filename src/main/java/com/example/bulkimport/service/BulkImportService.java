package com.example.bulkimport.service;

import com.example.bulkimport.config.ImportConfiguration;
import com.example.bulkimport.dto.ImportResult;
import com.example.bulkimport.dto.ProductDto;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

@Service
@RequiredArgsConstructor
@Slf4j
public class BulkImportService {

    private final ImportConfiguration config;
    private final JsonStreamParser jsonStreamParser;
    private final ValidationService validationService;
    private final CsvWriterService csvWriterService;
    private final PostgresCopyService postgresCopyService;

    /**
     * Import products from a JSON file.
     *
     * Pipeline:
     * 1. Stream JSON and parse products
     * 2. Validate in batches against database
     * 3. Write new products to inserts CSV
     * 4. Write changed products to updates CSV
     * 5. COPY inserts directly to products table
     * 6. COPY updates via staging table
     *
     * @param jsonFilePath path to JSON file containing array of products
     * @return import statistics
     */
    public ImportResult importJsonFile(Path jsonFilePath) throws IOException {
        log.info("Starting bulk import from: {}", jsonFilePath);
        long startTime = System.currentTimeMillis();

        // Warm up database cache to avoid cold-start penalty
        validationService.warmUpCache();

        ImportResult result = new ImportResult();

        Path insertCsvPath = Path.of(config.getCsv().getInsertFile());
        Path updateCsvPath = Path.of(config.getCsv().getUpdateFile());

        // Phase 1-3: Stream JSON, validate in batches, write to CSV
        long phaseStart = System.currentTimeMillis();
        processJsonToCsv(jsonFilePath, insertCsvPath, updateCsvPath, result);
        long phaseEnd = System.currentTimeMillis();

        // Combined time for parse + validate + CSV write
        long combinedTime = phaseEnd - phaseStart;
        result.setParseTimeMs(combinedTime);
        log.info("Phase 1-3 (Parse/Validate/CSV): {} ms", combinedTime);

        // Phase 4a: COPY inserts directly to products table
        if (result.getInsertCount() > 0) {
            long copyInsertStart = System.currentTimeMillis();
            postgresCopyService.copyInsertsToTable(insertCsvPath);
            long copyInsertEnd = System.currentTimeMillis();
            result.setCopyInsertTimeMs(copyInsertEnd - copyInsertStart);
            log.info("Phase 4a (COPY inserts): {} ms, {} rows",
                     result.getCopyInsertTimeMs(), result.getInsertCount());
        }

        // Phase 4b: COPY updates via staging table
        if (result.getUpdateCount() > 0) {
            long copyUpdateStart = System.currentTimeMillis();
            postgresCopyService.copyUpdatesViaStagingTable(updateCsvPath);
            long copyUpdateEnd = System.currentTimeMillis();
            result.setCopyUpdateTimeMs(copyUpdateEnd - copyUpdateStart);
            log.info("Phase 4b (COPY updates via staging): {} ms, {} rows",
                     result.getCopyUpdateTimeMs(), result.getUpdateCount());
        }

        // Calculate final statistics
        long totalTime = System.currentTimeMillis() - startTime;
        result.setTotalTimeMs(totalTime);
        long totalRecords = result.getInsertCount() + result.getUpdateCount() + result.getSkipCount();
        result.setThroughput(totalRecords * 1000.0 / totalTime);

        log.info("Import completed: {} inserts, {} updates, {} skipped in {} ms ({} records/sec)",
                 result.getInsertCount(), result.getUpdateCount(), result.getSkipCount(),
                 totalTime, String.format("%.2f", result.getThroughput()));

        // Cleanup temp CSV files
        cleanupTempFiles(insertCsvPath, updateCsvPath);

        return result;
    }

    private void processJsonToCsv(Path jsonFilePath, Path insertCsvPath,
                                   Path updateCsvPath, ImportResult result) throws IOException {

        List<ProductDto> batch = new ArrayList<>(config.getValidationBatchSize());
        final long[] batchCount = {0};
        final long[] totalValidationTimeMs = {0};
        final long[] startTime = {System.currentTimeMillis()};

        try (var insertWriter = csvWriterService.createCsvWriter(insertCsvPath);
             var updateWriter = csvWriterService.createCsvWriter(updateCsvPath)) {

            // Write CSV headers
            csvWriterService.writeHeader(insertWriter);
            csvWriterService.writeHeader(updateWriter);

            // Stream JSON and process in batches
            jsonStreamParser.streamProducts(jsonFilePath, productDto -> {
                batch.add(productDto);

                if (batch.size() >= config.getValidationBatchSize()) {
                    long validationStart = System.currentTimeMillis();
                    processBatch(batch, insertWriter, updateWriter, result);
                    totalValidationTimeMs[0] += System.currentTimeMillis() - validationStart;
                    batch.clear();
                    batchCount[0]++;

                    // Log progress every 20 batches (100k records with default batch size)
                    if (batchCount[0] % 20 == 0) {
                        long totalRecords = result.getInsertCount() + result.getUpdateCount() + result.getSkipCount();
                        long elapsed = System.currentTimeMillis() - startTime[0];
                        log.info("Progress: {} batches, {} records processed, {} ms elapsed (validation: {} ms)",
                                 String.format("%,d", batchCount[0]),
                                 String.format("%,d", totalRecords),
                                 String.format("%,d", elapsed),
                                 String.format("%,d", totalValidationTimeMs[0]));
                    }
                }
            });

            // Process remaining records
            if (!batch.isEmpty()) {
                processBatch(batch, insertWriter, updateWriter, result);
            }
        }

        log.info("CSV files created - Inserts: {}, Updates: {}, Total validation time: {} ms",
                 result.getInsertCount(), result.getUpdateCount(),
                 String.format("%,d", totalValidationTimeMs[0]));
    }

    private void processBatch(List<ProductDto> batch,
                              CsvWriterService.ProductCsvWriter insertWriter,
                              CsvWriterService.ProductCsvWriter updateWriter,
                              ImportResult result) {

        // Get codes for validation lookup
        List<String> codes = batch.stream()
                .map(ProductDto::getCode)
                .toList();

        // Query database for existing products
        Map<String, ProductDto> existingProducts = validationService.findExistingByCodes(codes);

        // Classify and write to appropriate CSV
        for (ProductDto dto : batch) {
            ProductDto existing = existingProducts.get(dto.getCode());

            if (existing == null) {
                // New product - write to inserts CSV
                csvWriterService.writeProduct(insertWriter, dto);
                result.incrementInsertCount();
            } else if (dto.hasChangesFrom(existing)) {
                // Existing product with changes - write to updates CSV
                csvWriterService.writeProduct(updateWriter, dto);
                result.incrementUpdateCount();
            } else {
                // No changes - skip
                result.incrementSkipCount();
            }
        }
    }

    private void cleanupTempFiles(Path... paths) {
        for (Path path : paths) {
            try {
                Files.deleteIfExists(path);
                log.debug("Cleaned up temp file: {}", path);
            } catch (IOException e) {
                log.warn("Failed to delete temp file: {}", path, e);
            }
        }
    }
}
