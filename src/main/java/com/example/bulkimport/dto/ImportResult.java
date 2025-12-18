package com.example.bulkimport.dto;

import lombok.Data;

import java.util.concurrent.atomic.AtomicLong;

@Data
public class ImportResult {

    private final AtomicLong insertCount = new AtomicLong(0);
    private final AtomicLong updateCount = new AtomicLong(0);
    private final AtomicLong skipCount = new AtomicLong(0);
    private long totalTimeMs;
    private double throughput;

    // Phase timing (in milliseconds)
    private long parseTimeMs;
    private long validationTimeMs;
    private long csvWriteTimeMs;
    private long copyInsertTimeMs;
    private long copyUpdateTimeMs;

    public void incrementInsertCount() {
        insertCount.incrementAndGet();
    }

    public void incrementUpdateCount() {
        updateCount.incrementAndGet();
    }

    public void incrementSkipCount() {
        skipCount.incrementAndGet();
    }

    public long getInsertCount() {
        return insertCount.get();
    }

    public long getUpdateCount() {
        return updateCount.get();
    }

    public long getSkipCount() {
        return skipCount.get();
    }

    public long getTotalRecords() {
        return getInsertCount() + getUpdateCount() + getSkipCount();
    }

    public String getSummary() {
        return String.format(
            "Import Summary:%n" +
            "  Total Records: %,d%n" +
            "  Inserts:       %,d%n" +
            "  Updates:       %,d%n" +
            "  Skipped:       %,d%n" +
            "  Total Time:    %,d ms%n" +
            "  Throughput:    %.2f records/sec%n" +
            "Phase Breakdown:%n" +
            "  Parse:         %,d ms%n" +
            "  Validation:    %,d ms%n" +
            "  CSV Write:     %,d ms%n" +
            "  COPY Inserts:  %,d ms%n" +
            "  COPY Updates:  %,d ms",
            getTotalRecords(),
            getInsertCount(),
            getUpdateCount(),
            getSkipCount(),
            totalTimeMs,
            throughput,
            parseTimeMs,
            validationTimeMs,
            csvWriteTimeMs,
            copyInsertTimeMs,
            copyUpdateTimeMs
        );
    }
}
