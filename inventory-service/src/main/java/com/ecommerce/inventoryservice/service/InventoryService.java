package com.ecommerce.inventoryservice.service;

import java.time.LocalDateTime;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import com.ecommerce.inventoryservice.client.ProductClient;
import com.ecommerce.inventoryservice.dto.InventoryRequest;
import com.ecommerce.inventoryservice.dto.StockCheckRequest;
import com.ecommerce.inventoryservice.dto.StockCheckResponse;
import com.ecommerce.inventoryservice.dto.StockCompensateRequest;
import com.ecommerce.inventoryservice.dto.StockCompensateResponse;
import com.ecommerce.inventoryservice.dto.StockReduceRequest;
import com.ecommerce.inventoryservice.dto.StockReduceResponse;
import com.ecommerce.inventoryservice.entity.Inventory;
import com.ecommerce.inventoryservice.entity.InventoryIdempotencyLog;
import com.ecommerce.inventoryservice.exception.InsufficientStockException;
import com.ecommerce.inventoryservice.exception.ResourceNotFoundException;
import com.ecommerce.inventoryservice.repository.InventoryIdempotencyLogRepository;
import com.ecommerce.inventoryservice.repository.InventoryRepository;

@Service
public class InventoryService {

    private static final Logger log = LoggerFactory.getLogger(InventoryService.class);

    private final InventoryRepository inventoryRepository;
    private final InventoryIdempotencyLogRepository idempotencyLogRepository;
    private final ProductClient productClient;
    private final TransactionTemplate transactionTemplate;

    @org.springframework.beans.factory.annotation.Autowired
    public InventoryService(
            InventoryRepository inventoryRepository,
            InventoryIdempotencyLogRepository idempotencyLogRepository,
            ProductClient productClient,
            PlatformTransactionManager transactionManager) {
        this.inventoryRepository = inventoryRepository;
        this.idempotencyLogRepository = idempotencyLogRepository;
        this.productClient = productClient;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
    }

    public InventoryService(
            InventoryRepository inventoryRepository,
            InventoryIdempotencyLogRepository idempotencyLogRepository,
            ProductClient productClient,
            TransactionTemplate transactionTemplate) {
        this.inventoryRepository = inventoryRepository;
        this.idempotencyLogRepository = idempotencyLogRepository;
        this.productClient = productClient;
        this.transactionTemplate = transactionTemplate;
    }

    // Add or update inventory stock
    @Transactional
    public Inventory addOrUpdateStock(InventoryRequest request) {
        // Step 1: Verify product exists in Product Service using actual product API response structure
        productClient.getProductById(request.getProductId());

        // Step 2: Save or update inventory record
        return inventoryRepository
                .findByProductIdAndWarehouseId(request.getProductId(), request.getWarehouseId())
                .map(existing -> {
                    existing.setQuantity(request.getQuantity());
                    log.info("Updated inventory for product {} at warehouse {} to {}", 
                            request.getProductId(), request.getWarehouseId(), request.getQuantity());
                    return inventoryRepository.save(existing);
                })
                .orElseGet(() -> {
                    Inventory newInventory = new Inventory(
                            request.getProductId(),
                            request.getWarehouseId(),
                            request.getQuantity()
                    );
                    log.info("Created new inventory for product {} at warehouse {} with quantity {}", 
                            request.getProductId(), request.getWarehouseId(), request.getQuantity());
                    return inventoryRepository.save(newInventory);
                });
    }

    // Get inventory across all warehouses for a given product
    @Transactional(readOnly = true)
    public List<Inventory> getInventoryByProductId(Long productId) {
        return inventoryRepository.findByProductId(productId);
    }

    // Check available stock
    @Transactional(readOnly = true)
    public StockCheckResponse checkStock(StockCheckRequest request) {
        return inventoryRepository
                .findByProductIdAndWarehouseId(request.getProductId(), request.getWarehouseId())
                .map(inv -> new StockCheckResponse(
                        request.getProductId(),
                        request.getWarehouseId(),
                        request.getQuantity(),
                        inv.getQuantity(),
                        inv.getQuantity() >= request.getQuantity()
                ))
                .orElse(new StockCheckResponse(
                        request.getProductId(),
                        request.getWarehouseId(),
                        request.getQuantity(),
                        0,
                        false
                ));
    }

    // Atomically reduce stock with database-enforced concurrent idempotency
    public StockReduceResponse reduceStock(StockReduceRequest request) {
        // 1. Fast-path check: if already processed, return stored successful response
        if (idempotencyLogRepository.existsByIdempotencyKey(request.getIdempotencyKey())) {
            log.info("Idempotent reduction request already processed for key: {}", request.getIdempotencyKey());
            Inventory current = inventoryRepository
                    .findByProductIdAndWarehouseId(request.getProductId(), request.getWarehouseId())
                    .orElseThrow(() -> new ResourceNotFoundException(
                            "Inventory record not found for product " + request.getProductId() + " in warehouse " + request.getWarehouseId()
                    ));
            return new StockReduceResponse(
                    true,
                    "Already processed (idempotent duplicate)",
                    current.getQuantity(),
                    request.getProductId(),
                    request.getWarehouseId()
            );
        }

        // 2. Transaction-safe reduction execution
        try {
            return transactionTemplate.execute(status -> {
                // Database-enforced uniqueness: persist idempotency record and flush
                InventoryIdempotencyLog logEntry = new InventoryIdempotencyLog(
                        request.getIdempotencyKey(),
                        "REDUCE",
                        null,
                        request.getProductId(),
                        request.getWarehouseId(),
                        request.getQuantity(),
                        LocalDateTime.now()
                );
                idempotencyLogRepository.saveAndFlush(logEntry);

                // Atomic conditional reduction query
                int updated = inventoryRepository.reduceStockAtomically(
                        request.getProductId(),
                        request.getWarehouseId(),
                        request.getQuantity()
                );

                if (updated == 0) {
                    Inventory existing = inventoryRepository
                            .findByProductIdAndWarehouseId(request.getProductId(), request.getWarehouseId())
                            .orElseThrow(() -> new ResourceNotFoundException(
                                    "Inventory record not found for product ID " + request.getProductId() +
                                    " in warehouse ID " + request.getWarehouseId()
                            ));

                    throw new InsufficientStockException(
                            "Insufficient stock for product " + request.getProductId() +
                            " at warehouse " + request.getWarehouseId() +
                            ". Available: " + existing.getQuantity() +
                            ", Requested: " + request.getQuantity()
                    );
                }

                Inventory current = inventoryRepository
                        .findByProductIdAndWarehouseId(request.getProductId(), request.getWarehouseId())
                        .orElseThrow(() -> new ResourceNotFoundException("Inventory not found after reduction"));

                log.info("Successfully reduced stock by {} for product {} at warehouse {}. Remaining: {}",
                        request.getQuantity(), request.getProductId(), request.getWarehouseId(), current.getQuantity());

                return new StockReduceResponse(
                        true,
                        "Stock reduced successfully",
                        current.getQuantity(),
                        request.getProductId(),
                        request.getWarehouseId()
                );
            });
        } catch (DataIntegrityViolationException ex) {
            // Concurrent duplicate request inserted the key in a parallel transaction that committed
            log.info("Concurrent duplicate reduction detected for key: {}", request.getIdempotencyKey());
            Inventory current = inventoryRepository
                    .findByProductIdAndWarehouseId(request.getProductId(), request.getWarehouseId())
                    .orElseThrow(() -> new ResourceNotFoundException(
                            "Inventory record not found for product " + request.getProductId() + " in warehouse " + request.getWarehouseId()
                    ));
            return new StockReduceResponse(
                    true,
                    "Already processed (concurrent duplicate)",
                    current.getQuantity(),
                    request.getProductId(),
                    request.getWarehouseId()
            );
        }
    }

    // Safe Saga compensation: restores deducted stock linked to original reduction
    public StockCompensateResponse compensateStock(StockCompensateRequest request) {
        String compKey = request.getCompensationKey();
        String reductionKey = request.getReductionIdempotencyKey() != null 
                ? request.getReductionIdempotencyKey() 
                : request.getCompensationKey();

        // 1. Fast-path check: if this compensationKey was already processed
        if (idempotencyLogRepository.existsByIdempotencyKey(compKey)) {
            log.info("Compensation key {} already processed. Skipping duplicate compensation.", compKey);
            return new StockCompensateResponse(
                    true,
                    "Already compensated (idempotent duplicate)",
                    request.getProductId(),
                    request.getWarehouseId(),
                    request.getQuantity()
            );
        }

        // 2. Check if this reduction has already been compensated
        if (idempotencyLogRepository.existsByActionTypeAndOriginalReductionKey("COMPENSATE", reductionKey)) {
            log.info("Reduction key {} has already been compensated. Skipping duplicate compensation.", reductionKey);
            return new StockCompensateResponse(
                    true,
                    "Already compensated for reduction (idempotent duplicate)",
                    request.getProductId(),
                    request.getWarehouseId(),
                    request.getQuantity()
            );
        }

        // 3. Verify that a valid prior reduction exists for this key
        idempotencyLogRepository
                .findByIdempotencyKey(reductionKey)
                .filter(logEntry -> "REDUCE".equalsIgnoreCase(logEntry.getActionType()))
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Cannot compensate: No prior successful reduction found for key: " + reductionKey
                ));

        // 4. Verify inventory record exists for (productId, warehouseId). Do not create arbitrary records!
        if (inventoryRepository.findByProductIdAndWarehouseId(request.getProductId(), request.getWarehouseId()).isEmpty()) {
            throw new ResourceNotFoundException(
                    "Inventory record not found for product " + request.getProductId() + " in warehouse " + request.getWarehouseId()
            );
        }

        // 5. Execute transactional compensation
        try {
            return transactionTemplate.execute(status -> {
                InventoryIdempotencyLog compLog = new InventoryIdempotencyLog(
                        compKey,
                        "COMPENSATE",
                        reductionKey,
                        request.getProductId(),
                        request.getWarehouseId(),
                        request.getQuantity(),
                        LocalDateTime.now()
                );
                idempotencyLogRepository.saveAndFlush(compLog);

                inventoryRepository.restoreStockAtomically(
                        request.getProductId(),
                        request.getWarehouseId(),
                        request.getQuantity()
                );

                log.info("Successfully compensated/restored {} items for product {} at warehouse {} (CompKey: {}, ReductionKey: {})",
                        request.getQuantity(), request.getProductId(), request.getWarehouseId(), compKey, reductionKey);

                return new StockCompensateResponse(
                        true,
                        "Stock compensated successfully",
                        request.getProductId(),
                        request.getWarehouseId(),
                        request.getQuantity()
                );
            });
        } catch (DataIntegrityViolationException ex) {
            log.info("Concurrent duplicate compensation detected for key: {}", compKey);
            return new StockCompensateResponse(
                    true,
                    "Already compensated (concurrent duplicate)",
                    request.getProductId(),
                    request.getWarehouseId(),
                    request.getQuantity()
            );
        }
    }
}
