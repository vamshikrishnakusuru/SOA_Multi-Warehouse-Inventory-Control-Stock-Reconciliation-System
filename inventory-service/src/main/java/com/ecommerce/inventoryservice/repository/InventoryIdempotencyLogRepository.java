package com.ecommerce.inventoryservice.repository;

import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

import com.ecommerce.inventoryservice.entity.InventoryIdempotencyLog;

public interface InventoryIdempotencyLogRepository extends JpaRepository<InventoryIdempotencyLog, Long> {

    boolean existsByIdempotencyKey(String idempotencyKey);

    Optional<InventoryIdempotencyLog> findByIdempotencyKey(String idempotencyKey);

    boolean existsByActionTypeAndOriginalReductionKey(String actionType, String originalReductionKey);

    Optional<InventoryIdempotencyLog> findByActionTypeAndOriginalReductionKey(String actionType, String originalReductionKey);
}
