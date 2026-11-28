package com.ecommerce.inventoryservice.dto;

public class StockCompensateResponse {

    private boolean success;
    private String message;
    private Long productId;
    private Long warehouseId;
    private Integer restoredQuantity;
    private String status;

    public StockCompensateResponse() {
    }

    public StockCompensateResponse(boolean success, String message, Long productId, Long warehouseId, Integer restoredQuantity) {
        this.success = success;
        this.message = message;
        this.productId = productId;
        this.warehouseId = warehouseId;
        this.restoredQuantity = restoredQuantity;
        this.status = success ? "COMPENSATED" : "FAILED";
    }

    public StockCompensateResponse(Long productId, Long warehouseId, Integer restoredQuantity, String status) {
        this.productId = productId;
        this.warehouseId = warehouseId;
        this.restoredQuantity = restoredQuantity;
        this.status = status;
        this.success = !"FAILED".equalsIgnoreCase(status);
        this.message = status;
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

    public Integer getRestoredQuantity() {
        return restoredQuantity;
    }

    public void setRestoredQuantity(Integer restoredQuantity) {
        this.restoredQuantity = restoredQuantity;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }
}
