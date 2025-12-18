package com.example.bulkimport.dto;

import com.fasterxml.jackson.annotation.JsonFormat;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Objects;

@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ProductDto {

    private String code;
    private String name;
    private String sku;
    private String category;
    private String subcategory;
    private String brand;
    private String supplier;
    private String status;
    private String description;
    private String notes;
    private String specifications;
    private BigDecimal price;
    private Integer quantity;
    private BigDecimal weight;
    private BigDecimal rating;
    private Long viewCount;

    @JsonFormat(pattern = "yyyy-MM-dd'T'HH:mm:ss")
    private LocalDateTime createdAt;

    @JsonFormat(pattern = "yyyy-MM-dd'T'HH:mm:ss")
    private LocalDateTime updatedAt;

    @JsonFormat(pattern = "yyyy-MM-dd")
    private LocalDate lastOrderDate;

    @JsonFormat(pattern = "yyyy-MM-dd")
    private LocalDate expirationDate;

    private Boolean active;
    private Boolean featured;
    private Boolean inStock;
    private Boolean taxable;

    /**
     * Compares all fields (except code which is the key) to determine if this DTO
     * represents a changed record compared to another.
     */
    public boolean hasChangesFrom(ProductDto other) {
        if (other == null) {
            return true;
        }
        return !Objects.equals(this.name, other.name)
            || !Objects.equals(this.sku, other.sku)
            || !Objects.equals(this.category, other.category)
            || !Objects.equals(this.subcategory, other.subcategory)
            || !Objects.equals(this.brand, other.brand)
            || !Objects.equals(this.supplier, other.supplier)
            || !Objects.equals(this.status, other.status)
            || !Objects.equals(this.description, other.description)
            || !Objects.equals(this.notes, other.notes)
            || !Objects.equals(this.specifications, other.specifications)
            || !equalsDecimal(this.price, other.price)
            || !Objects.equals(this.quantity, other.quantity)
            || !equalsDecimal(this.weight, other.weight)
            || !equalsDecimal(this.rating, other.rating)
            || !Objects.equals(this.viewCount, other.viewCount)
            || !Objects.equals(this.createdAt, other.createdAt)
            || !Objects.equals(this.updatedAt, other.updatedAt)
            || !Objects.equals(this.lastOrderDate, other.lastOrderDate)
            || !Objects.equals(this.expirationDate, other.expirationDate)
            || !Objects.equals(this.active, other.active)
            || !Objects.equals(this.featured, other.featured)
            || !Objects.equals(this.inStock, other.inStock)
            || !Objects.equals(this.taxable, other.taxable);
    }

    private boolean equalsDecimal(BigDecimal a, BigDecimal b) {
        if (a == null && b == null) {
            return true;
        }
        if (a == null || b == null) {
            return false;
        }
        return a.compareTo(b) == 0;
    }
}
