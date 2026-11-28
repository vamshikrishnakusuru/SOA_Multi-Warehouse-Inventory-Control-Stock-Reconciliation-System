package com.ecommerce.inventoryservice.dto;

public class StockCheckResponse {

    private Long productId;
    private Long warehouseId;
    private Integer requestedQuantity;
    private Integer availableQuantity;
    private boolean available;

    public StockCheckResponse() {
    }

    public StockCheckResponse(Long productId, Long warehouseId, Integer requestedQuantity, Integer availableQuantity, boolean available) {
        this.productId = productId;
        this.warehouseId = warehouseId;
        this.requestedQuantity = requestedQuantity;
        this.availableQuantity = availableQuantity;
        this.available = available;
    }

    public StockCheckResponse(Long productId, Long warehouseId, Integer requestedQuantity, boolean available) {
        this.productId = productId;
        this.warehouseId = warehouseId;
        this.requestedQuantity = requestedQuantity;
        this.availableQuantity = available ? requestedQuantity : 0;
        this.available = available;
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

    public Integer getRequestedQuantity() {
        return requestedQuantity;
    }

    public void setRequestedQuantity(Integer requestedQuantity) {
        this.requestedQuantity = requestedQuantity;
    }

    public Integer getAvailableQuantity() {
        return availableQuantity;
    }

    public void setAvailableQuantity(Integer availableQuantity) {
        this.availableQuantity = availableQuantity;
    }

    public boolean isAvailable() {
        return available;
    }

    public void setAvailable(boolean available) {
        this.available = available;
    }
}
