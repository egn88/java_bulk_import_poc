package com.example.bulkimport.service;

import com.example.bulkimport.dto.ProductDto;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;

import java.sql.Array;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
@Slf4j
public class ValidationService {

    private final JdbcTemplate jdbcTemplate;

    // SQL using ANY with array - much faster than IN clause with many placeholders
    private static final String FIND_BY_CODES_SQL = """
        SELECT code, name, sku, category, subcategory, brand, supplier, status,
               description, notes, specifications,
               price, quantity, weight, rating, view_count,
               created_at, updated_at, last_order_date, expiration_date,
               active, featured, in_stock, taxable
        FROM products
        WHERE code = ANY(?)
        """;

    /**
     * Warms up the database cache by touching the index.
     * This helps avoid cold-cache slowdowns on the first validation batches.
     */
    public void warmUpCache() {
        log.debug("Warming up database cache...");
        long start = System.currentTimeMillis();

        // Touch the index by counting - forces index into shared_buffers
        Long count = jdbcTemplate.queryForObject(
            "SELECT COUNT(*) FROM products", Long.class);

        // Also do a sample query to warm up the query plan cache
        jdbcTemplate.query(
            "SELECT code FROM products LIMIT 1000",
            (rs, rowNum) -> rs.getString("code")
        );

        long elapsed = System.currentTimeMillis() - start;
        log.info("Cache warmup complete: {} products in index, took {} ms", count, elapsed);
    }

    /**
     * Find existing products by codes for validation.
     * Uses PostgreSQL ANY(array) which is more efficient than IN clause for large lists.
     *
     * @param codes list of product codes to look up
     * @return map of code to existing ProductDto
     */
    public Map<String, ProductDto> findExistingByCodes(List<String> codes) {
        if (codes.isEmpty()) {
            return Collections.emptyMap();
        }

        List<ProductDto> existing = jdbcTemplate.execute(
            (Connection conn) -> {
                Array sqlArray = conn.createArrayOf("varchar", codes.toArray(new String[0]));
                try (PreparedStatement ps = conn.prepareStatement(FIND_BY_CODES_SQL)) {
                    ps.setArray(1, sqlArray);
                    try (ResultSet rs = ps.executeQuery()) {
                        List<ProductDto> results = new ArrayList<>();
                        ProductDtoRowMapper mapper = new ProductDtoRowMapper();
                        int rowNum = 0;
                        while (rs.next()) {
                            results.add(mapper.mapRow(rs, rowNum++));
                        }
                        return results;
                    }
                } finally {
                    sqlArray.free();
                }
            }
        );

        log.debug("Found {} existing products out of {} codes", existing.size(), codes.size());

        return existing.stream()
                .collect(Collectors.toMap(ProductDto::getCode, p -> p));
    }

    private static class ProductDtoRowMapper implements RowMapper<ProductDto> {
        @Override
        public ProductDto mapRow(ResultSet rs, int rowNum) throws SQLException {
            return ProductDto.builder()
                .code(rs.getString("code"))
                .name(rs.getString("name"))
                .sku(rs.getString("sku"))
                .category(rs.getString("category"))
                .subcategory(rs.getString("subcategory"))
                .brand(rs.getString("brand"))
                .supplier(rs.getString("supplier"))
                .status(rs.getString("status"))
                .description(rs.getString("description"))
                .notes(rs.getString("notes"))
                .specifications(rs.getString("specifications"))
                .price(rs.getBigDecimal("price"))
                .quantity(rs.getObject("quantity", Integer.class))
                .weight(rs.getBigDecimal("weight"))
                .rating(rs.getBigDecimal("rating"))
                .viewCount(rs.getObject("view_count", Long.class))
                .createdAt(rs.getTimestamp("created_at") != null ?
                          rs.getTimestamp("created_at").toLocalDateTime() : null)
                .updatedAt(rs.getTimestamp("updated_at") != null ?
                          rs.getTimestamp("updated_at").toLocalDateTime() : null)
                .lastOrderDate(rs.getDate("last_order_date") != null ?
                              rs.getDate("last_order_date").toLocalDate() : null)
                .expirationDate(rs.getDate("expiration_date") != null ?
                               rs.getDate("expiration_date").toLocalDate() : null)
                .active(rs.getObject("active", Boolean.class))
                .featured(rs.getObject("featured", Boolean.class))
                .inStock(rs.getObject("in_stock", Boolean.class))
                .taxable(rs.getObject("taxable", Boolean.class))
                .build();
        }
    }
}
