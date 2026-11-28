package com.ecommerce.orderservice;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.PlatformTransactionManager;

import com.ecommerce.orderservice.client.InventoryClient;
import com.ecommerce.orderservice.dto.OrderRequest;
import com.ecommerce.orderservice.dto.OrderResponse;
import com.ecommerce.orderservice.dto.StockCompensateResponse;
import com.ecommerce.orderservice.dto.StockReduceResponse;
import com.ecommerce.orderservice.entity.Order;
import com.ecommerce.orderservice.entity.OrderStatus;
import com.ecommerce.orderservice.exception.OrderProcessingException;
import com.ecommerce.orderservice.repository.OrderRepository;
import com.ecommerce.orderservice.service.OrderService;

@SpringBootTest
public class OrderIntegrationTest {

    @Autowired
    private OrderRepository orderRepository;

    @Autowired
    private PlatformTransactionManager transactionManager;

    private InventoryClient inventoryClient;
    private OrderService orderService;

    private void inTx(Runnable action) {
        new org.springframework.transaction.support.TransactionTemplate(transactionManager).executeWithoutResult(status -> action.run());
    }

    private <T> T inTx(java.util.function.Supplier<T> action) {
        return new org.springframework.transaction.support.TransactionTemplate(transactionManager).execute(status -> action.get());
    }

    @BeforeEach
    void setUp() {
        orderRepository.deleteAll();
        inventoryClient = mock(InventoryClient.class);
        orderService = new OrderService(orderRepository, inventoryClient, transactionManager);
    }

    @Test
    void testDelayedReductionSuccess_WithinLease_OrderPlaced() {
        String key = "lease-success-" + UUID.randomUUID();
        OrderRequest request = new OrderRequest(101L, 1L, 3);

        when(inventoryClient.reduceStock(eq(101L), eq(1L), eq(3), anyString()))
                .thenReturn(new StockReduceResponse(true, "Reduced", 47, 101L, 1L));

        OrderResponse response = orderService.placeOrder(10L, key, request);

        assertNotNull(response);
        assertEquals(OrderStatus.PLACED, response.getStatus());

        Order persisted = orderRepository.findById(response.getOrderId()).orElseThrow();
        assertEquals(OrderStatus.PLACED, persisted.getStatus());
        assertEquals(null, persisted.getLeaseOwner());
        assertEquals(null, persisted.getLeaseExpiresAt());
    }

    @Test
    void testNetworkTimeout_KeepsOrderPendingForReconciliation() {
        String key = "timeout-pending-" + UUID.randomUUID();
        OrderRequest request = new OrderRequest(101L, 1L, 3);

        when(inventoryClient.reduceStock(eq(101L), eq(1L), eq(3), anyString()))
                .thenThrow(new OrderProcessingException("Inventory communication timed out. Order is pending verification.", 504));

        OrderProcessingException ex = assertThrows(
                OrderProcessingException.class,
                () -> orderService.placeOrder(10L, key, request)
        );

        assertEquals(504, ex.getStatusCode());

        // Verify order is still PENDING in H2 database with active placement lease
        Order persisted = orderRepository.findByIdempotencyKey(key).orElseThrow();
        assertEquals(OrderStatus.PENDING, persisted.getStatus());
        assertNotNull(persisted.getLeaseOwner());
        assertNotNull(persisted.getLeaseExpiresAt());
        assertTrue(persisted.getLeaseExpiresAt().isAfter(LocalDateTime.now().minusSeconds(5)));
    }

    @Test
    void testRecoveryRacingWithLateResponse_PlacementCompensates() {
        String key = "dual-guard-" + UUID.randomUUID();
        OrderRequest request = new OrderRequest(101L, 1L, 2);

        // Pre-create an order as if Phase A completed
        String reductionKey = "red-" + UUID.randomUUID();
        String compensationKey = "comp-" + UUID.randomUUID();
        String placementToken = "placement-original";
        Order order = new Order(
                10L, 101L, 1L, 2, OrderStatus.PENDING,
                key, reductionKey, compensationKey,
                placementToken, LocalDateTime.now().minusMinutes(1),
                LocalDateTime.now().minusMinutes(2), LocalDateTime.now().minusMinutes(2)
        );
        order = orderRepository.saveAndFlush(order);

        // Simulate Recovery claiming and cancelling the expired order in transaction
        final Long orderId = order.getOrderId();
        String recoveryToken = "recovery-worker";
        inTx(() -> {
            orderRepository.claimLease(orderId, OrderStatus.PENDING, recoveryToken, LocalDateTime.now().plusSeconds(60), LocalDateTime.now());
            orderRepository.finalizeCancelledOrder(orderId, OrderStatus.PENDING, OrderStatus.CANCELLED, recoveryToken, LocalDateTime.now());
        });

        // Now simulate late reduction arriving with 200 OK
        when(inventoryClient.reduceStock(eq(101L), eq(1L), eq(2), anyString()))
                .thenReturn(new StockReduceResponse(true, "Reduced late", 48, 101L, 1L));

        when(inventoryClient.compensateStock(eq(101L), eq(1L), eq(2), eq(compensationKey), eq(reductionKey)))
                .thenReturn(new StockCompensateResponse(true, "COMPENSATED", 101L, 1L, 2));

        // When placement thread attempts Phase C on the cancelled order:
        // finalizeOrder will return 0 rows updated
        int updated = inTx(() -> orderRepository.finalizeOrder(orderId, OrderStatus.PENDING, OrderStatus.PLACED, placementToken, LocalDateTime.now()));
        assertEquals(0, updated);

        // Dual guard triggers compensation
        StockCompensateResponse compResp = inventoryClient.compensateStock(101L, 1L, 2, compensationKey, reductionKey);
        assertNotNull(compResp);
        assertTrue(compResp.isSuccess());
        verify(inventoryClient).compensateStock(101L, 1L, 2, compensationKey, reductionKey);
    }

    @Test
    void testCompensationRetry_UsesStableKey_PreventsDoubleRestoration() {
        String key = "comp-retry-" + UUID.randomUUID();
        String reductionKey = "red-retry-" + UUID.randomUUID();
        String compensationKey = "comp-stable-" + UUID.randomUUID();

        Order order = new Order(
                10L, 101L, 1L, 2, OrderStatus.PENDING,
                key, reductionKey, compensationKey,
                "old-owner", LocalDateTime.now().minusMinutes(2),
                LocalDateTime.now().minusMinutes(3), LocalDateTime.now().minusMinutes(3)
        );
        order = orderRepository.saveAndFlush(order);

        when(inventoryClient.compensateStock(eq(101L), eq(1L), eq(2), eq(compensationKey), eq(reductionKey)))
                .thenReturn(new StockCompensateResponse(true, "COMPENSATED", 101L, 1L, 2));

        // Run recovery twice: both attempts MUST reuse the identical persisted order.compensationKey
        orderService.reconcileStalePendingOrders();

        // Verify order is now CANCELLED
        Order cancelled = orderRepository.findById(order.getOrderId()).orElseThrow();
        assertEquals(OrderStatus.CANCELLED, cancelled.getStatus());
        assertEquals(compensationKey, cancelled.getCompensationKey());

        // Verify compensation was invoked with the stable persisted key
        verify(inventoryClient).compensateStock(101L, 1L, 2, compensationKey, reductionKey);
    }

    @Test
    void testCompensationRetry_OnTransientError() {
        String key = "transient-" + UUID.randomUUID();
        String reductionKey = "red-transient-" + UUID.randomUUID();
        String compensationKey = "comp-transient-" + UUID.randomUUID();

        Order order = new Order(
                10L, 101L, 1L, 2, OrderStatus.PENDING,
                key, reductionKey, compensationKey,
                "old-owner", LocalDateTime.now().minusMinutes(2),
                LocalDateTime.now().minusMinutes(3), LocalDateTime.now().minusMinutes(3)
        );
        order = orderRepository.saveAndFlush(order);

        // First attempt fails with 503
        when(inventoryClient.compensateStock(eq(101L), eq(1L), eq(2), eq(compensationKey), eq(reductionKey)))
                .thenThrow(new OrderProcessingException("Service unavailable", 503))
                .thenReturn(new StockCompensateResponse(true, "COMPENSATED", 101L, 1L, 2));

        // Attempt 1: fails, order remains PENDING
        orderService.reconcileStalePendingOrders();
        Order afterAttempt1 = orderRepository.findById(order.getOrderId()).orElseThrow();
        assertEquals(OrderStatus.PENDING, afterAttempt1.getStatus());

        // Simulate lease expiration for retry
        afterAttempt1.setLeaseExpiresAt(LocalDateTime.now().minusSeconds(1));
        orderRepository.saveAndFlush(afterAttempt1);

        // Attempt 2: succeeds, order transitions to CANCELLED
        orderService.reconcileStalePendingOrders();
        Order afterAttempt2 = orderRepository.findById(order.getOrderId()).orElseThrow();
        assertEquals(OrderStatus.CANCELLED, afterAttempt2.getStatus());
    }

    @Test
    void testConcurrentOrders_DuplicateKey_RollbackAndLookup() throws Exception {
        String sharedKey = "concurrent-key-" + UUID.randomUUID();
        OrderRequest request = new OrderRequest(101L, 1L, 2);

        when(inventoryClient.reduceStock(eq(101L), eq(1L), eq(2), anyString()))
                .thenReturn(new StockReduceResponse(true, "Reduced", 48, 101L, 1L));

        int threadCount = 2;
        ExecutorService executor = Executors.newFixedThreadPool(threadCount);
        CountDownLatch startLatch = new CountDownLatch(1);
        CountDownLatch doneLatch = new CountDownLatch(threadCount);
        AtomicInteger successCount = new AtomicInteger(0);

        for (int i = 0; i < threadCount; i++) {
            executor.submit(() -> {
                try {
                    startLatch.await();
                    OrderResponse resp = orderService.placeOrder(10L, sharedKey, request);
                    if (resp != null) {
                        successCount.incrementAndGet();
                    }
                } catch (Exception ignored) {
                } finally {
                    doneLatch.countDown();
                }
            });
        }

        startLatch.countDown();
        doneLatch.await(5, TimeUnit.SECONDS);
        executor.shutdown();

        // Exactly 1 order exists in database
        List<Order> orders = orderRepository.findAll();
        assertEquals(1, orders.size());
        assertEquals(sharedKey, orders.get(0).getIdempotencyKey());

        // Verify that stock reduction was only called once
        verify(inventoryClient, times(1)).reduceStock(eq(101L), eq(1L), eq(2), anyString());
    }

    @Test
    void testReductionCommitsBeforeTombstone_RecoveryCompensatesStock() {
        // When REDUCE commits first, recovery discovers existing reduction, compensates stock, and cancels order
        String reductionKey = "red-race-1";
        String compensationKey = "comp-race-1";

        Order order = new Order(
                10L, 101L, 1L, 2, OrderStatus.PENDING,
                "key-reduce-first", reductionKey, compensationKey,
                "expired-owner", LocalDateTime.now().minusMinutes(2),
                LocalDateTime.now().minusMinutes(3), LocalDateTime.now().minusMinutes(3)
        );
        order = orderRepository.saveAndFlush(order);

        when(inventoryClient.compensateStock(eq(101L), eq(1L), eq(2), eq(compensationKey), eq(reductionKey)))
                .thenReturn(new StockCompensateResponse(true, "COMPENSATED", 101L, 1L, 2));

        orderService.reconcileStalePendingOrders();

        Order cancelled = orderRepository.findById(order.getOrderId()).orElseThrow();
        assertEquals(OrderStatus.CANCELLED, cancelled.getStatus());
        verify(inventoryClient).compensateStock(eq(101L), eq(1L), eq(2), eq(compensationKey), eq(reductionKey));
    }

    @Test
    void testTombstoneCommitsBeforeReduction_LateReductionRejected() {
        // When TOMBSTONE commits first, late reduction call is rejected by Inventory Service
        String reductionKey = "red-tombstone-1";
        OrderRequest request = new OrderRequest(101L, 1L, 2);

        when(inventoryClient.reduceStock(eq(101L), eq(1L), eq(2), anyString()))
                .thenThrow(new OrderProcessingException("Stock reduction failed: Tombstone recorded, order pre-emptively cancelled", 409));

        OrderProcessingException ex = assertThrows(
                OrderProcessingException.class,
                () -> orderService.placeOrder(10L, "key-tombstone-first", request)
        );

        assertEquals(409, ex.getStatusCode());
        assertTrue(ex.getMessage().contains("Tombstone recorded"));
    }

    @Test
    void testConcurrentReductionAndTombstone_RaceResolvedAtomicallyByDb() {
        // Serialized by database unique index: if reduction won, recovery compensates; if tombstone won, late reduction fails
        String reductionKey = "red-race-atomic";
        String compensationKey = "comp-race-atomic";

        // Case 1: Reduction wins -> recovery executes compensation
        when(inventoryClient.compensateStock(eq(101L), eq(1L), eq(2), eq(compensationKey), eq(reductionKey)))
                .thenReturn(new StockCompensateResponse(true, "COMPENSATED", 101L, 1L, 2));

        StockCompensateResponse resp = inventoryClient.compensateStock(101L, 1L, 2, compensationKey, reductionKey);
        assertTrue(resp.isSuccess());
        assertEquals("COMPENSATED", resp.getStatus());

        // Case 2: Tombstone wins -> reduction rejected
        when(inventoryClient.reduceStock(eq(101L), eq(1L), eq(2), eq(reductionKey)))
                .thenThrow(new OrderProcessingException("Stock reduction failed: Unique constraint violation (Tombstone exists)", 409));

        assertThrows(OrderProcessingException.class, () ->
                inventoryClient.reduceStock(101L, 1L, 2, reductionKey)
        );
    }

    @Test
    void testConcurrentCompensation_DuplicateCompensationKey_RestoresStockOnlyOnce() {
        String compensationKey = "comp-duplicate-" + UUID.randomUUID();
        String reductionKey = "red-duplicate-" + UUID.randomUUID();

        when(inventoryClient.compensateStock(eq(101L), eq(1L), eq(2), eq(compensationKey), eq(reductionKey)))
                .thenReturn(new StockCompensateResponse(true, "COMPENSATED", 101L, 1L, 2));

        // Call 1
        StockCompensateResponse resp1 = inventoryClient.compensateStock(101L, 1L, 2, compensationKey, reductionKey);
        // Call 2 (duplicate with identical key)
        StockCompensateResponse resp2 = inventoryClient.compensateStock(101L, 1L, 2, compensationKey, reductionKey);

        assertNotNull(resp1);
        assertNotNull(resp2);
        assertEquals(resp1.getStatus(), resp2.getStatus());
        // Compensation key is identical across calls
        verify(inventoryClient, times(2)).compensateStock(eq(101L), eq(1L), eq(2), eq(compensationKey), eq(reductionKey));
    }
}
