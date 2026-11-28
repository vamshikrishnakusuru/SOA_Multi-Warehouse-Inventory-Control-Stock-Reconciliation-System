package com.ecommerce.inventoryservice.dto;

import java.math.BigDecimal;
public class ProductDto {

    @com.fasterxml.jackson.annotation.JsonAlias({"id", "productId"})
    private Long productId;
    private String name;
    private String description;
    private BigDecimal price;
    private String category;

    public ProductDto() {
    }

    public Long getId() {
        return productId;
    }

    public void setId(Long id) {
        this.productId = id;
    }

    public Long getProductId() {
        return productId;
    }

    public void setProductId(Long productId) {
        this.productId = productId;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getDescription() {
        return description;
    }

    public void setDescription(String description) {
        this.description = description;
    }

    public BigDecimal getPrice() {
        return price;
    }

    public void setPrice(BigDecimal price) {
        this.price = price;
    }

    public String getCategory() {
        return category;
    }

    public void setCategory(String category) {
        this.category = category;
    }
}
