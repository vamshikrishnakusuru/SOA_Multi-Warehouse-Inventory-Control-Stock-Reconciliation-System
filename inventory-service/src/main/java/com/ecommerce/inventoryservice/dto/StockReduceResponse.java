package com.ecommerce.inventoryservice.dto;

public class StockReduceResponse {

    private boolean success;
    private String message;
    private Integer remainingStock;
    private Long productId;
    private Long warehouseId;

    public StockReduceResponse() {
    }

    public StockReduceResponse(boolean success, String message, Integer remainingStock, Long productId, Long warehouseId) {
        this.success = success;
        this.message = message;
        this.remainingStock = remainingStock;
        this.productId = productId;
        this.warehouseId = warehouseId;
    }

    public StockReduceResponse(Long productId, Long warehouseId, Integer remainingStock) {
        this(true, "Stock reduced successfully", remainingStock, productId, warehouseId);
    }

    public boolean isSuccess() {
        return success;
    }

    public void setSuccess(boolean success) {
        this.success = success;
    }

    public String getMessage() {
        return message;
    }

    public void setMessage(String message) {
        this.message = message;
    }

    public Integer getRemainingStock() {
        return remainingStock;
    }

    public void setRemainingStock(Integer remainingStock) {
        this.remainingStock = remainingStock;
    }

    public Integer getRemainingQuantity() {
        return remainingStock;
    }

    public void setRemainingQuantity(Integer remainingQuantity) {
        this.remainingStock = remainingQuantity;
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
}
