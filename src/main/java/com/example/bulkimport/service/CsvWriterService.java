package com.example.bulkimport.service;

import com.example.bulkimport.dto.ProductDto;
import de.siegmar.fastcsv.writer.CsvWriter;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.io.Closeable;
import java.io.IOException;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.format.DateTimeFormatter;

@Service
@Slf4j
public class CsvWriterService {

    private static final DateTimeFormatter TIMESTAMP_FORMATTER =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final DateTimeFormatter DATE_FORMATTER =
            DateTimeFormatter.ofPattern("yyyy-MM-dd");

    // Column order must match COPY command exactly
    private static final String[] HEADERS = {
        "code", "name", "sku", "category", "subcategory", "brand", "supplier", "status",
        "description", "notes", "specifications",
        "price", "quantity", "weight", "rating", "view_count",
        "created_at", "updated_at", "last_order_date", "expiration_date",
        "active", "featured", "in_stock", "taxable"
    };

    public ProductCsvWriter createCsvWriter(Path filePath) throws IOException {
        log.debug("Creating CSV writer for: {}", filePath);
        Writer writer = Files.newBufferedWriter(filePath, StandardCharsets.UTF_8);
        CsvWriter csvWriter = CsvWriter.builder().build(writer);
        return new ProductCsvWriter(csvWriter, writer);
    }

    public void writeHeader(ProductCsvWriter writer) {
        writer.getCsvWriter().writeRecord(HEADERS);
    }

    public void writeProduct(ProductCsvWriter writer, ProductDto product) {
        writer.getCsvWriter().writeRecord(
            nullSafe(product.getCode()),
            nullSafe(product.getName()),
            nullSafe(product.getSku()),
            nullSafe(product.getCategory()),
            nullSafe(product.getSubcategory()),
            nullSafe(product.getBrand()),
            nullSafe(product.getSupplier()),
            nullSafe(product.getStatus()),
            nullSafe(product.getDescription()),
            nullSafe(product.getNotes()),
            nullSafe(product.getSpecifications()),
            nullSafe(product.getPrice()),
            nullSafe(product.getQuantity()),
            nullSafe(product.getWeight()),
            nullSafe(product.getRating()),
            nullSafe(product.getViewCount()),
            formatTimestamp(product.getCreatedAt()),
            formatTimestamp(product.getUpdatedAt()),
            formatDate(product.getLastOrderDate()),
            formatDate(product.getExpirationDate()),
            nullSafe(product.getActive()),
            nullSafe(product.getFeatured()),
            nullSafe(product.getInStock()),
            nullSafe(product.getTaxable())
        );
    }

    private String nullSafe(Object value) {
        return value == null ? "" : value.toString();
    }

    private String formatTimestamp(java.time.LocalDateTime dateTime) {
        return dateTime == null ? "" : dateTime.format(TIMESTAMP_FORMATTER);
    }

    private String formatDate(java.time.LocalDate date) {
        return date == null ? "" : date.format(DATE_FORMATTER);
    }

    public static class ProductCsvWriter implements Closeable {
        private final CsvWriter csvWriter;
        private final Writer underlyingWriter;

        public ProductCsvWriter(CsvWriter csvWriter, Writer underlyingWriter) {
            this.csvWriter = csvWriter;
            this.underlyingWriter = underlyingWriter;
        }

        public CsvWriter getCsvWriter() {
            return csvWriter;
        }

        @Override
        public void close() throws IOException {
            csvWriter.close();
            underlyingWriter.close();
        }
    }
}
