package com.example.bulkimport.config;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;

@Configuration
@ConfigurationProperties(prefix = "bulk-import")
@Getter
@Setter
public class ImportConfiguration {

    private int batchSize = 10000;
    private int validationBatchSize = 5000;
    private CsvConfig csv = new CsvConfig();
    private String stagingTable = "staging_products";

    @Getter
    @Setter
    public static class CsvConfig {
        private String insertFile = "/tmp/bulk-import-inserts.csv";
        private String updateFile = "/tmp/bulk-import-updates.csv";
    }
}
