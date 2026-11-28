package com.ecommerce.inventoryservice.entity;

import java.time.LocalDateTime;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;

@Entity
@Table(
    name = "inventory_idempotency_log",
    indexes = {
        @Index(name = "idx_idempotency_key", columnList = "idempotency_key", unique = true)
    }
)
public class InventoryIdempotencyLog {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "idempotency_key", nullable = false, unique = true)
    private String idempotencyKey;

    @Column(name = "action_type", nullable = false)
    private String actionType; // REDUCE or COMPENSATE

    @Column(name = "original_reduction_key")
    private String originalReductionKey;

    @Column(name = "product_id", nullable = false)
    private Long productId;

    @Column(name = "warehouse_id", nullable = false)
    private Long warehouseId;

    @Column(name = "quantity", nullable = false)
    private Integer quantity;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    public InventoryIdempotencyLog() {
    }

    public InventoryIdempotencyLog(
            String idempotencyKey,
            String actionType,
            String originalReductionKey,
            Long productId,
            Long warehouseId,
            Integer quantity,
            LocalDateTime createdAt) {
        this.idempotencyKey = idempotencyKey;
        this.actionType = actionType;
        this.originalReductionKey = originalReductionKey;
        this.productId = productId;
        this.warehouseId = warehouseId;
        this.quantity = quantity;
        this.createdAt = createdAt;
    }

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public String getIdempotencyKey() {
        return idempotencyKey;
    }

    public void setIdempotencyKey(String idempotencyKey) {
        this.idempotencyKey = idempotencyKey;
    }

    public String getActionType() {
        return actionType;
    }

    public void setActionType(String actionType) {
        this.actionType = actionType;
    }

    public String getOriginalReductionKey() {
        return originalReductionKey;
    }

    public void setOriginalReductionKey(String originalReductionKey) {
        this.originalReductionKey = originalReductionKey;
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

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(LocalDateTime createdAt) {
        this.createdAt = createdAt;
    }
}
