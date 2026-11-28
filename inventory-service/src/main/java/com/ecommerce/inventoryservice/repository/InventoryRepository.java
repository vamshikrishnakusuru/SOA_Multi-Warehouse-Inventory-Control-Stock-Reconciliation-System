package com.ecommerce.inventoryservice.repository;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.ecommerce.inventoryservice.entity.Inventory;

public interface InventoryRepository extends JpaRepository<Inventory, Long> {

    List<Inventory> findByProductId(Long productId);

    Optional<Inventory> findByProductIdAndWarehouseId(Long productId, Long warehouseId);

    @Modifying
    @Query("UPDATE Inventory i SET i.quantity = i.quantity - :quantity " +
           "WHERE i.productId = :productId AND i.warehouseId = :warehouseId AND i.quantity >= :quantity")
    int reduceStockAtomically(
            @Param("productId") Long productId,
            @Param("warehouseId") Long warehouseId,
            @Param("quantity") Integer quantity
    );

    @Modifying
    @Query("UPDATE Inventory i SET i.quantity = i.quantity + :quantity " +
           "WHERE i.productId = :productId AND i.warehouseId = :warehouseId")
    int restoreStockAtomically(
            @Param("productId") Long productId,
            @Param("warehouseId") Long warehouseId,
            @Param("quantity") Integer quantity
    );
}
