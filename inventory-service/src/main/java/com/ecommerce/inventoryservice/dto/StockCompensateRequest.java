package com.ecommerce.inventoryservice.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

public class StockCompensateRequest {

    @NotNull(message = "Product ID is required")
    private Long productId;

    @NotNull(message = "Warehouse ID is required")
    private Long warehouseId;

    @NotNull(message = "Quantity is required")
    @Positive(message = "Quantity must be greater than zero")
    private Integer quantity;

    @NotBlank(message = "Compensation key is required for idempotency")
    private String compensationKey;

    @NotBlank(message = "Original reduction idempotency key is required")
    private String reductionIdempotencyKey;

    public StockCompensateRequest() {
    }

    public StockCompensateRequest(Long productId, Long warehouseId, Integer quantity, String compensationKey, String reductionIdempotencyKey) {
        this.productId = productId;
        this.warehouseId = warehouseId;
        this.quantity = quantity;
        this.compensationKey = compensationKey;
        this.reductionIdempotencyKey = reductionIdempotencyKey;
    }

    public StockCompensateRequest(Long productId, Long warehouseId, Integer quantity, String compensationKey) {
        this(productId, warehouseId, quantity, compensationKey, compensationKey);
    }

    public Long getProductId() {
        return productId;
    }

    public void setProductId(Long productId) {
        this.productId = productId;
    }

    public Long getWarehouseId() {
        return warehouseId;
    }

    public void setWarehouseId(Long warehouseId) {
        this.warehouseId = warehouseId;
    }

    public Integer getQuantity() {
        return quantity;
    }

    public void setQuantity(Integer quantity) {
        this.quantity = quantity;
    }

    public String getCompensationKey() {
        return compensationKey;
    }

    public void setCompensationKey(String compensationKey) {
        this.compensationKey = compensationKey;
    }

    public String getReductionIdempotencyKey() {
        return reductionIdempotencyKey;
    }

    public void setReductionIdempotencyKey(String reductionIdempotencyKey) {
        this.reductionIdempotencyKey = reductionIdempotencyKey;
    }
}
