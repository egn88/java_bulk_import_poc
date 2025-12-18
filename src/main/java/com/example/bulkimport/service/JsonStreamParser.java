package com.example.bulkimport.service;

import com.example.bulkimport.dto.ProductDto;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonToken;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.function.Consumer;

@Service
@Slf4j
public class JsonStreamParser {

    private final ObjectMapper objectMapper;

    public JsonStreamParser() {
        this.objectMapper = new ObjectMapper();
        this.objectMapper.registerModule(new JavaTimeModule());
    }

    /**
     * Streams products from a JSON array file, invoking the consumer for each product.
     * Uses Jackson Streaming API for memory-efficient processing of large files.
     *
     * @param jsonFilePath path to the JSON file containing an array of products
     * @param productConsumer consumer to process each parsed product
     * @return total number of products parsed
     */
    public long streamProducts(Path jsonFilePath, Consumer<ProductDto> productConsumer)
            throws IOException {

        log.info("Starting JSON stream parsing: {}", jsonFilePath);
        long count = 0;
        long startTime = System.currentTimeMillis();

        try (InputStream inputStream = Files.newInputStream(jsonFilePath);
             JsonParser parser = objectMapper.getFactory().createParser(inputStream)) {

            // Expect array start
            if (parser.nextToken() != JsonToken.START_ARRAY) {
                throw new IllegalStateException("Expected JSON array, got: " + parser.currentToken());
            }

            // Iterate through array elements
            while (parser.nextToken() != JsonToken.END_ARRAY) {
                ProductDto product = objectMapper.readValue(parser, ProductDto.class);
                productConsumer.accept(product);
                count++;

                // Log progress every 100k records
                if (count % 100_000 == 0) {
                    long elapsed = System.currentTimeMillis() - startTime;
                    double rate = count * 1000.0 / elapsed;
                    log.info("Parsed {} records in {} ms ({} records/sec)",
                             String.format("%,d", count),
                             String.format("%,d", elapsed),
                             String.format("%.2f", rate));
                }
            }
        }

        long totalTime = System.currentTimeMillis() - startTime;
        log.info("JSON parsing complete: {} records in {} ms",
                 String.format("%,d", count), String.format("%,d", totalTime));
        return count;
    }
}
