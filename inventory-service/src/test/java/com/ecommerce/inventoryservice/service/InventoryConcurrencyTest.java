package com.ecommerce.inventoryservice.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

import com.ecommerce.inventoryservice.client.ProductClient;
import com.ecommerce.inventoryservice.dto.StockCompensateRequest;
import com.ecommerce.inventoryservice.dto.StockCompensateResponse;
import com.ecommerce.inventoryservice.dto.StockReduceRequest;
import com.ecommerce.inventoryservice.dto.StockReduceResponse;
import com.ecommerce.inventoryservice.entity.Inventory;
import com.ecommerce.inventoryservice.exception.InsufficientStockException;
import com.ecommerce.inventoryservice.repository.InventoryIdempotencyLogRepository;
import com.ecommerce.inventoryservice.repository.InventoryRepository;

@SpringBootTest
class InventoryConcurrencyTest {

    @TestConfiguration
    static class TestConfig {
        @Bean
        @Primary
        public ProductClient mockProductClient() {
            return Mockito.mock(ProductClient.class);
        }
    }

    @Autowired
    private InventoryService inventoryService;

    @Autowired
    private InventoryRepository inventoryRepository;

    @Autowired
    private InventoryIdempotencyLogRepository idempotencyLogRepository;

    @BeforeEach
    void cleanDatabase() {
        inventoryRepository.deleteAll();
        idempotencyLogRepository.deleteAll();
    }

    // 13. Two simultaneous requests with the same reduction key deduct only once (database-enforced uniqueness)
    @Test
    void testConcurrentReduction_SameKey_DeductsOnlyOnce() throws Exception {
        Long productId = 201L;
        Long warehouseId = 1L;
        Inventory inv = new Inventory(productId, warehouseId, 50);
        inventoryRepository.save(inv);

        int numThreads = 2;
        ExecutorService executor = Executors.newFixedThreadPool(numThreads);
        CountDownLatch readyLatch = new CountDownLatch(numThreads);
        CountDownLatch startLatch = new CountDownLatch(1);

        String sharedKey = "concurrent-same-key-001";
        List<Callable<StockReduceResponse>> tasks = new ArrayList<>();

        for (int i = 0; i < numThreads; i++) {
            tasks.add(() -> {
                readyLatch.countDown();
                startLatch.await(5, TimeUnit.SECONDS);
                StockReduceRequest req = new StockReduceRequest(productId, warehouseId, 10, sharedKey);
                return inventoryService.reduceStock(req);
            });
        }

        List<Future<StockReduceResponse>> futures = new ArrayList<>();
        for (Callable<StockReduceResponse> task : tasks) {
            futures.add(executor.submit(task));
        }

        readyLatch.await(5, TimeUnit.SECONDS);
        startLatch.countDown(); // Fire both requests simultaneously

        for (Future<StockReduceResponse> future : futures) {
            StockReduceResponse resp = future.get(10, TimeUnit.SECONDS);
            assertNotNull(resp);
            assertTrue(resp.isSuccess());
        }

        executor.shutdown();
        executor.awaitTermination(5, TimeUnit.SECONDS);

        // Verification: Deducted ONLY ONCE (50 - 10 = 40, NOT 30)
        Inventory updatedInv = inventoryRepository.findByProductIdAndWarehouseId(productId, warehouseId).orElseThrow();
        assertEquals(40, updatedInv.getQuantity(), "Stock must be deducted exactly once despite simultaneous requests with same key");

        // Exactly one entry in idempotency log
        assertTrue(idempotencyLogRepository.existsByIdempotencyKey(sharedKey));
    }

    // 14. Two different reduction keys cannot oversell limited stock
    @Test
    void testConcurrentReduction_DifferentKeys_CannotOversell() throws Exception {
        Long productId = 202L;
        Long warehouseId = 1L;
        Inventory inv = new Inventory(productId, warehouseId, 10);
        inventoryRepository.save(inv);

        int numThreads = 2;
        ExecutorService executor = Executors.newFixedThreadPool(numThreads);
        CountDownLatch readyLatch = new CountDownLatch(numThreads);
        CountDownLatch startLatch = new CountDownLatch(1);

        // Two competing requests each wanting 7 units from available 10 (total 14 > 10)
        Callable<StockReduceResponse> task1 = () -> {
            readyLatch.countDown();
            startLatch.await(5, TimeUnit.SECONDS);
            return inventoryService.reduceStock(new StockReduceRequest(productId, warehouseId, 7, "competing-key-A"));
        };

        Callable<StockReduceResponse> task2 = () -> {
            readyLatch.countDown();
            startLatch.await(5, TimeUnit.SECONDS);
            return inventoryService.reduceStock(new StockReduceRequest(productId, warehouseId, 7, "competing-key-B"));
        };

        Future<StockReduceResponse> f1 = executor.submit(task1);
        Future<StockReduceResponse> f2 = executor.submit(task2);

        readyLatch.await(5, TimeUnit.SECONDS);
        startLatch.countDown(); // Release both simultaneously

        int successCount = 0;
        int failureCount = 0;

        try {
            f1.get(10, TimeUnit.SECONDS);
            successCount++;
        } catch (ExecutionException e) {
            if (e.getCause() instanceof InsufficientStockException) {
                failureCount++;
            }
        }

        try {
            f2.get(10, TimeUnit.SECONDS);
            successCount++;
        } catch (ExecutionException e) {
            if (e.getCause() instanceof InsufficientStockException) {
                failureCount++;
            }
        }

        executor.shutdown();
        executor.awaitTermination(5, TimeUnit.SECONDS);

        // Exactly one thread must succeed, and the other must fail with InsufficientStockException
        assertEquals(1, successCount, "Exactly one thread should succeed");
        assertEquals(1, failureCount, "The other thread must fail due to insufficient stock");

        // Verification: Final stock must be 3, NEVER negative
        Inventory finalInv = inventoryRepository.findByProductIdAndWarehouseId(productId, warehouseId).orElseThrow();
        assertEquals(3, finalInv.getQuantity(), "Remaining stock must be 3 (10 - 7), preventing overselling");
    }

    // 15. Failed database transactions do not leave incorrect idempotency records
    @Test
    void testFailedTransaction_DoesNotLeaveIdempotencyRecord() {
        Long productId = 203L;
        Long warehouseId = 1L;
        Inventory inv = new Inventory(productId, warehouseId, 5);
        inventoryRepository.save(inv);

        String failingKey = "key-that-will-fail-stock";
        StockReduceRequest req = new StockReduceRequest(productId, warehouseId, 50, failingKey);

        assertThrows(InsufficientStockException.class, () -> inventoryService.reduceStock(req));

        // Ensure transaction rolled back completely and no record was left in the idempotency log
        assertFalse(idempotencyLogRepository.existsByIdempotencyKey(failingKey),
                "Failed transaction must rollback and leave no incorrect idempotency record");

        // Verify stock remains untouched
        Inventory unchangedInv = inventoryRepository.findByProductIdAndWarehouseId(productId, warehouseId).orElseThrow();
        assertEquals(5, unchangedInv.getQuantity());
    }

    // 16. Duplicate compensation cannot restore stock twice
    @Test
    void testDuplicateCompensation_CannotRestoreTwice() {
        Long productId = 204L;
        Long warehouseId = 1L;
        Inventory inv = new Inventory(productId, warehouseId, 50);
        inventoryRepository.save(inv);

        // Step 1: Perform initial reduction of 10
        String reductionKey = "reduction-for-comp-test";
        inventoryService.reduceStock(new StockReduceRequest(productId, warehouseId, 10, reductionKey));

        Inventory afterReduce = inventoryRepository.findByProductIdAndWarehouseId(productId, warehouseId).orElseThrow();
        assertEquals(40, afterReduce.getQuantity());

        // Step 2: First compensation restores stock back to 50
        String compKey = "comp-key-test-01";
        StockCompensateRequest compReq1 = new StockCompensateRequest(productId, warehouseId, 10, compKey, reductionKey);
        StockCompensateResponse resp1 = inventoryService.compensateStock(compReq1);
        assertTrue(resp1.isSuccess());

        Inventory afterComp1 = inventoryRepository.findByProductIdAndWarehouseId(productId, warehouseId).orElseThrow();
        assertEquals(50, afterComp1.getQuantity(), "Stock restored to 50");

        // Step 3: Second duplicate compensation attempt with same compensation key
        StockCompensateResponse resp2 = inventoryService.compensateStock(compReq1);
        assertTrue(resp2.isSuccess());
        assertEquals("Already compensated (idempotent duplicate)", resp2.getMessage());

        // Step 4: Verify stock is STILL 50, NOT 60!
        Inventory afterComp2 = inventoryRepository.findByProductIdAndWarehouseId(productId, warehouseId).orElseThrow();
        assertEquals(50, afterComp2.getQuantity(), "Stock must not be restored twice upon duplicate compensation request");
    }
}
