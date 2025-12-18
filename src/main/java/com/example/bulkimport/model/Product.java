package com.example.bulkimport.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

@Entity
@Table(name = "products", indexes = {
    @Index(name = "idx_product_code", columnList = "code", unique = true),
    @Index(name = "idx_product_sku", columnList = "sku"),
    @Index(name = "idx_product_category", columnList = "category")
})
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class Product {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    // VARCHAR fields (8 columns)
    @Column(name = "code", nullable = false, unique = true, length = 50)
    private String code;

    @Column(name = "name", nullable = false, length = 255)
    private String name;

    @Column(name = "sku", length = 100)
    private String sku;

    @Column(name = "category", length = 100)
    private String category;

    @Column(name = "subcategory", length = 100)
    private String subcategory;

    @Column(name = "brand", length = 100)
    private String brand;

    @Column(name = "supplier", length = 150)
    private String supplier;

    @Column(name = "status", length = 50)
    private String status;

    // TEXT fields (3 columns)
    @Column(name = "description", columnDefinition = "TEXT")
    private String description;

    @Column(name = "notes", columnDefinition = "TEXT")
    private String notes;

    @Column(name = "specifications", columnDefinition = "TEXT")
    private String specifications;

    // NUMERIC fields (5 columns)
    @Column(name = "price", precision = 12, scale = 2)
    private BigDecimal price;

    @Column(name = "quantity")
    private Integer quantity;

    @Column(name = "weight", precision = 10, scale = 3)
    private BigDecimal weight;

    @Column(name = "rating", precision = 3, scale = 2)
    private BigDecimal rating;

    @Column(name = "view_count")
    private Long viewCount;

    // DATE/TIMESTAMP fields (4 columns)
    @Column(name = "created_at")
    private LocalDateTime createdAt;

    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

    @Column(name = "last_order_date")
    private LocalDate lastOrderDate;

    @Column(name = "expiration_date")
    private LocalDate expirationDate;

    // BOOLEAN fields (4 columns)
    @Column(name = "active")
    private Boolean active;

    @Column(name = "featured")
    private Boolean featured;

    @Column(name = "in_stock")
    private Boolean inStock;

    @Column(name = "taxable")
    private Boolean taxable;
}
