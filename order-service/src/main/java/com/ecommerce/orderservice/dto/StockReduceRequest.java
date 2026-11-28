package com.ecommerce.orderservice.dto;

public class StockReduceRequest {
    private Long productId;
    private Long warehouseId;
    private Integer quantity;
    private String idempotencyKey;

    public StockReduceRequest() {
    }

    public StockReduceRequest(Long productId, Long warehouseId, Integer quantity, String idempotencyKey) {
        this.productId = productId;
        this.warehouseId = warehouseId;
        this.quantity = quantity;
        this.idempotencyKey = idempotencyKey;
    }

    public StockReduceRequest(Long productId, Long warehouseId, Integer quantity) {
        this.productId = productId;
        this.warehouseId = warehouseId;
        this.quantity = quantity;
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

    public String getIdempotencyKey() {
        return idempotencyKey;
    }

    public void setIdempotencyKey(String idempotencyKey) {
        this.idempotencyKey = idempotencyKey;
    }
}
