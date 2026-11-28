package com.ecommerce.orderservice.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.ecommerce.orderservice.client.InventoryClient;
import com.ecommerce.orderservice.dto.OrderRequest;
import com.ecommerce.orderservice.dto.OrderResponse;
import com.ecommerce.orderservice.dto.StockCompensateResponse;
import com.ecommerce.orderservice.dto.StockReduceResponse;
import com.ecommerce.orderservice.entity.Order;
import com.ecommerce.orderservice.entity.OrderStatus;
import com.ecommerce.orderservice.exception.OrderAccessDeniedException;
import com.ecommerce.orderservice.exception.OrderProcessingException;
import com.ecommerce.orderservice.exception.ResourceNotFoundException;
import com.ecommerce.orderservice.repository.OrderRepository;

@ExtendWith(MockitoExtension.class)
class OrderServiceTest {

    @Mock
    private OrderRepository orderRepository;

    @Mock
    private InventoryClient inventoryClient;

    private OrderService orderService;

    @BeforeEach
    void setUp() {
        orderService = new OrderService(orderRepository, inventoryClient);
    }

    @Test
    void testPlaceOrder_Success() {
        OrderRequest request = new OrderRequest(101L, 1L, 2);
        String idempotencyKey = "key-test-1";

        when(orderRepository.findByIdempotencyKey(idempotencyKey)).thenReturn(Optional.empty());

        Order pendingOrder = new Order(
                10L, 101L, 1L, 2, OrderStatus.PENDING,
                idempotencyKey, "red-key-1", "comp-key-1",
                "placement-token", LocalDateTime.now().plusSeconds(60),
                LocalDateTime.now(), LocalDateTime.now()
        );
        pendingOrder.setOrderId(5001L);

        when(orderRepository.saveAndFlush(any(Order.class))).thenReturn(pendingOrder);
        when(inventoryClient.reduceStock(eq(101L), eq(1L), eq(2), anyString()))
                .thenReturn(new StockReduceResponse(true, "Reduced", 48, 101L, 1L));
        when(orderRepository.finalizeOrder(eq(5001L), eq(OrderStatus.PENDING), eq(OrderStatus.PLACED), anyString(), any(LocalDateTime.class)))
                .thenReturn(1);

        OrderResponse response = orderService.placeOrder(10L, idempotencyKey, request);

        assertNotNull(response);
        assertEquals(5001L, response.getOrderId());
        assertEquals(10L, response.getUserId());
        assertEquals(OrderStatus.PLACED, response.getStatus());
        assertEquals(2, response.getQuantity());

        verify(orderRepository).saveAndFlush(any(Order.class));
        verify(inventoryClient).reduceStock(eq(101L), eq(1L), eq(2), anyString());
        verify(orderRepository).finalizeOrder(eq(5001L), eq(OrderStatus.PENDING), eq(OrderStatus.PLACED), anyString(), any(LocalDateTime.class));
        verify(inventoryClient, never()).compensateStock(any(), any(), any(), any(), any());
    }

    @Test
    void testPlaceOrder_MissingIdempotencyKey_Throws400() {
        OrderRequest request = new OrderRequest(101L, 1L, 2);

        OrderProcessingException ex = assertThrows(
                OrderProcessingException.class,
                () -> orderService.placeOrder(10L, "", request)
        );

        assertEquals(400, ex.getStatusCode());
        verify(orderRepository, never()).saveAndFlush(any());
        verify(inventoryClient, never()).reduceStock(any(), any(), any(), any());
    }

    @Test
    void testPlaceOrder_InsufficientStock_Rejected() {
        OrderRequest request = new OrderRequest(101L, 1L, 100);
        String idempotencyKey = "key-test-insufficient";

        when(orderRepository.findByIdempotencyKey(idempotencyKey)).thenReturn(Optional.empty());

        Order pendingOrder = new Order(
                10L, 101L, 1L, 100, OrderStatus.PENDING,
                idempotencyKey, "red-key-2", "comp-key-2",
                "placement-token", LocalDateTime.now().plusSeconds(60),
                LocalDateTime.now(), LocalDateTime.now()
        );
        pendingOrder.setOrderId(5002L);

        when(orderRepository.saveAndFlush(any(Order.class))).thenReturn(pendingOrder);
        when(inventoryClient.reduceStock(eq(101L), eq(1L), eq(100), anyString()))
                .thenThrow(new OrderProcessingException("Insufficient stock", 409));

        OrderProcessingException ex = assertThrows(
                OrderProcessingException.class,
                () -> orderService.placeOrder(10L, idempotencyKey, request)
        );

        assertEquals(409, ex.getStatusCode());
        verify(orderRepository).finalizeOrder(eq(5002L), eq(OrderStatus.PENDING), eq(OrderStatus.FAILED), anyString(), any(LocalDateTime.class));
        verify(inventoryClient, never()).compensateStock(any(), any(), any(), any(), any());
    }

    @Test
    void testPlaceOrder_ProductNotFound_Rejected() {
        OrderRequest request = new OrderRequest(999L, 1L, 1);
        String idempotencyKey = "key-test-404";

        when(orderRepository.findByIdempotencyKey(idempotencyKey)).thenReturn(Optional.empty());

        Order pendingOrder = new Order(
                10L, 999L, 1L, 1, OrderStatus.PENDING,
                idempotencyKey, "red-key-3", "comp-key-3",
                "placement-token", LocalDateTime.now().plusSeconds(60),
                LocalDateTime.now(), LocalDateTime.now()
        );
        pendingOrder.setOrderId(5003L);

        when(orderRepository.saveAndFlush(any(Order.class))).thenReturn(pendingOrder);
        when(inventoryClient.reduceStock(eq(999L), eq(1L), eq(1), anyString()))
                .thenThrow(new OrderProcessingException("Product not found", 404));

        OrderProcessingException ex = assertThrows(
                OrderProcessingException.class,
                () -> orderService.placeOrder(10L, idempotencyKey, request)
        );

        assertEquals(404, ex.getStatusCode());
        verify(orderRepository).finalizeOrder(eq(5003L), eq(OrderStatus.PENDING), eq(OrderStatus.FAILED), anyString(), any(LocalDateTime.class));
        verify(inventoryClient, never()).compensateStock(any(), any(), any(), any(), any());
    }

    @Test
    void testPlaceOrder_PhaseCLeaseLost_CompensatesWithStableKey() {
        OrderRequest request = new OrderRequest(101L, 1L, 2);
        String idempotencyKey = "key-test-lease-lost";

        when(orderRepository.findByIdempotencyKey(idempotencyKey)).thenReturn(Optional.empty());

        Order pendingOrder = new Order(
                10L, 101L, 1L, 2, OrderStatus.PENDING,
                idempotencyKey, "red-key-4", "comp-key-4",
                "placement-token", LocalDateTime.now().plusSeconds(60),
                LocalDateTime.now(), LocalDateTime.now()
        );
        pendingOrder.setOrderId(5004L);

        when(orderRepository.saveAndFlush(any(Order.class))).thenReturn(pendingOrder);
        when(inventoryClient.reduceStock(eq(101L), eq(1L), eq(2), anyString()))
                .thenReturn(new StockReduceResponse(true, "Reduced", 48, 101L, 1L));
        // Phase C finalizeOrder returns 0 (lease lost to recovery during extreme delay)
        when(orderRepository.finalizeOrder(eq(5004L), eq(OrderStatus.PENDING), eq(OrderStatus.PLACED), anyString(), any(LocalDateTime.class)))
                .thenReturn(0);

        OrderProcessingException ex = assertThrows(
                OrderProcessingException.class,
                () -> orderService.placeOrder(10L, idempotencyKey, request)
        );

        assertEquals(409, ex.getStatusCode());
        // Verify Dual-Guard immediately compensates using stable key
        verify(inventoryClient).compensateStock(eq(101L), eq(1L), eq(2), eq("comp-key-4"), eq("red-key-4"));
    }

    @Test
    void testPlaceOrder_Idempotency_SameKeyAndPayload_ReturnsExistingOrder() {
        OrderRequest request = new OrderRequest(101L, 1L, 2);
        String idempotencyKey = "key-existing";

        Order existing = new Order(
                10L, 101L, 1L, 2, OrderStatus.PLACED,
                idempotencyKey, "red-k", "comp-k",
                null, null, LocalDateTime.now(), LocalDateTime.now()
        );
        existing.setOrderId(6001L);

        when(orderRepository.findByIdempotencyKey(idempotencyKey)).thenReturn(Optional.of(existing));

        OrderResponse response = orderService.placeOrder(10L, idempotencyKey, request);

        assertNotNull(response);
        assertEquals(6001L, response.getOrderId());
        assertEquals(OrderStatus.PLACED, response.getStatus());

        // Zero additional reduction calls
        verify(inventoryClient, never()).reduceStock(any(), any(), any(), any());
        verify(orderRepository, never()).saveAndFlush(any());
    }

    @Test
    void testPlaceOrder_Idempotency_DuplicateWhilePending_ReturnsPendingWithoutSecondReduction() {
        OrderRequest request = new OrderRequest(101L, 1L, 2);
        String idempotencyKey = "key-in-flight";

        Order inFlight = new Order(
                10L, 101L, 1L, 2, OrderStatus.PENDING,
                idempotencyKey, "red-k", "comp-k",
                "placement-1", LocalDateTime.now().plusSeconds(60),
                LocalDateTime.now(), LocalDateTime.now()
        );
        inFlight.setOrderId(6002L);

        when(orderRepository.findByIdempotencyKey(idempotencyKey)).thenReturn(Optional.of(inFlight));

        OrderResponse response = orderService.placeOrder(10L, idempotencyKey, request);

        assertNotNull(response);
        assertEquals(6002L, response.getOrderId());
        assertEquals(OrderStatus.PENDING, response.getStatus());

        // Zero additional reduction calls
        verify(inventoryClient, never()).reduceStock(any(), any(), any(), any());
    }

    @Test
    void testPlaceOrder_Idempotency_SameKeyDifferentPayload_Throws409() {
        OrderRequest request = new OrderRequest(101L, 1L, 5); // different quantity
        String idempotencyKey = "key-conflict";

        Order existing = new Order(
                10L, 101L, 1L, 2, OrderStatus.PLACED, // original was qty 2
                idempotencyKey, "red-k", "comp-k",
                null, null, LocalDateTime.now(), LocalDateTime.now()
        );
        existing.setOrderId(6003L);

        when(orderRepository.findByIdempotencyKey(idempotencyKey)).thenReturn(Optional.of(existing));

        OrderProcessingException ex = assertThrows(
                OrderProcessingException.class,
                () -> orderService.placeOrder(10L, idempotencyKey, request)
        );

        assertEquals(409, ex.getStatusCode());
        assertTrue(ex.getMessage().contains("Idempotency conflict"));
        verify(inventoryClient, never()).reduceStock(any(), any(), any(), any());
    }

    @Test
    void testUser_GetMyOrders_ReturnsOnlyOwnOrders() {
        Order o1 = new Order(10L, 101L, 1L, 2, OrderStatus.PLACED, "k1", "r1", "c1", null, null, LocalDateTime.now(), LocalDateTime.now());
        o1.setOrderId(1L);

        when(orderRepository.findByUserId(10L)).thenReturn(List.of(o1));

        List<OrderResponse> orders = orderService.getAllOrders(10L, "USER");

        assertEquals(1, orders.size());
        assertEquals(10L, orders.get(0).getUserId());
        verify(orderRepository).findByUserId(10L);
        verify(orderRepository, never()).findAll();
    }

    @Test
    void testAdmin_GetAllOrders_ReturnsAllUsersOrders() {
        Order o1 = new Order(10L, 101L, 1L, 2, OrderStatus.PLACED, "k1", "r1", "c1", null, null, LocalDateTime.now(), LocalDateTime.now());
        o1.setOrderId(1L);
        Order o2 = new Order(20L, 102L, 2L, 5, OrderStatus.PLACED, "k2", "r2", "c2", null, null, LocalDateTime.now(), LocalDateTime.now());
        o2.setOrderId(2L);

        when(orderRepository.findAll()).thenReturn(List.of(o1, o2));

        List<OrderResponse> orders = orderService.getAllOrders(99L, "ADMIN");

        assertEquals(2, orders.size());
        verify(orderRepository).findAll();
        verify(orderRepository, never()).findByUserId(anyLong());
    }

    @Test
    void testUser_GetOrderById_OwnOrder_Success() {
        Order o1 = new Order(10L, 101L, 1L, 2, OrderStatus.PLACED, "k1", "r1", "c1", null, null, LocalDateTime.now(), LocalDateTime.now());
        o1.setOrderId(1L);

        when(orderRepository.findById(1L)).thenReturn(Optional.of(o1));

        OrderResponse response = orderService.getOrderById(1L, 10L, "USER");

        assertNotNull(response);
        assertEquals(1L, response.getOrderId());
        assertEquals(10L, response.getUserId());
    }

    @Test
    void testUser_GetOrderById_OtherUserOrder_Forbidden() {
        Order o1 = new Order(20L, 101L, 1L, 2, OrderStatus.PLACED, "k1", "r1", "c1", null, null, LocalDateTime.now(), LocalDateTime.now());
        o1.setOrderId(1L);

        when(orderRepository.findById(1L)).thenReturn(Optional.of(o1));

        assertThrows(
                OrderAccessDeniedException.class,
                () -> orderService.getOrderById(1L, 10L, "USER") // User 10 accessing User 20's order
        );
    }

    @Test
    void testAdmin_GetOrderById_AnyUserOrder_Success() {
        Order o1 = new Order(20L, 101L, 1L, 2, OrderStatus.PLACED, "k1", "r1", "c1", null, null, LocalDateTime.now(), LocalDateTime.now());
        o1.setOrderId(1L);

        when(orderRepository.findById(1L)).thenReturn(Optional.of(o1));

        OrderResponse response = orderService.getOrderById(1L, 99L, "ADMIN"); // Admin 99 accessing User 20's order

        assertNotNull(response);
        assertEquals(1L, response.getOrderId());
        assertEquals(20L, response.getUserId());
    }

    @Test
    void testGetOrderById_NotFound() {
        when(orderRepository.findById(999L)).thenReturn(Optional.empty());

        assertThrows(ResourceNotFoundException.class, () -> orderService.getOrderById(999L, 10L, "USER"));
    }

    @Test
    void testCrashRecovery_StockWasDeducted_CompensatesAndCancels() {
        Order stale = new Order(10L, 101L, 1L, 2, OrderStatus.PENDING, "k-stale", "r-stale", "comp-stale", "old-lease", LocalDateTime.now().minusMinutes(2), LocalDateTime.now().minusMinutes(2), LocalDateTime.now().minusMinutes(2));
        stale.setOrderId(7001L);

        when(orderRepository.findStaleOrders(eq(OrderStatus.PENDING), any(LocalDateTime.class)))
                .thenReturn(List.of(stale));
        when(orderRepository.claimLease(eq(7001L), eq(OrderStatus.PENDING), anyString(), any(LocalDateTime.class), any(LocalDateTime.class)))
                .thenReturn(1);
        when(inventoryClient.compensateStock(eq(101L), eq(1L), eq(2), eq("comp-stale"), eq("r-stale")))
                .thenReturn(new StockCompensateResponse(true, "COMPENSATED", 101L, 1L, 2));

        orderService.reconcileStalePendingOrders();

        verify(inventoryClient).compensateStock(eq(101L), eq(1L), eq(2), eq("comp-stale"), eq("r-stale"));
        verify(orderRepository).finalizeCancelledOrder(eq(7001L), eq(OrderStatus.PENDING), eq(OrderStatus.CANCELLED), anyString(), any(LocalDateTime.class));
    }

    @Test
    void testCrashRecovery_Specific404_CancelsWithoutError() {
        Order stale = new Order(10L, 101L, 1L, 2, OrderStatus.PENDING, "k-stale-2", "r-stale-2", "comp-stale-2", "old-lease", LocalDateTime.now().minusMinutes(2), LocalDateTime.now().minusMinutes(2), LocalDateTime.now().minusMinutes(2));
        stale.setOrderId(7002L);

        when(orderRepository.findStaleOrders(eq(OrderStatus.PENDING), any(LocalDateTime.class)))
                .thenReturn(List.of(stale));
        when(orderRepository.claimLease(eq(7002L), eq(OrderStatus.PENDING), anyString(), any(LocalDateTime.class), any(LocalDateTime.class)))
                .thenReturn(1);
        when(inventoryClient.compensateStock(eq(101L), eq(1L), eq(2), eq("comp-stale-2"), eq("r-stale-2")))
                .thenReturn(new StockCompensateResponse(true, "No prior successful reduction found: order safely cancelled", 101L, 1L, 0));

        orderService.reconcileStalePendingOrders();

        verify(orderRepository).finalizeCancelledOrder(eq(7002L), eq(OrderStatus.PENDING), eq(OrderStatus.CANCELLED), anyString(), any(LocalDateTime.class));
    }

    @Test
    void testCrashRecovery_NetworkUncertainty_RetriesLater() {
        Order stale = new Order(10L, 101L, 1L, 2, OrderStatus.PENDING, "k-stale-3", "r-stale-3", "comp-stale-3", "old-lease", LocalDateTime.now().minusMinutes(2), LocalDateTime.now().minusMinutes(2), LocalDateTime.now().minusMinutes(2));
        stale.setOrderId(7003L);

        when(orderRepository.findStaleOrders(eq(OrderStatus.PENDING), any(LocalDateTime.class)))
                .thenReturn(List.of(stale));
        when(orderRepository.claimLease(eq(7003L), eq(OrderStatus.PENDING), anyString(), any(LocalDateTime.class), any(LocalDateTime.class)))
                .thenReturn(1);
        when(inventoryClient.compensateStock(eq(101L), eq(1L), eq(2), eq("comp-stale-3"), eq("r-stale-3")))
                .thenThrow(new OrderProcessingException("Inventory Service unavailable", 503));

        orderService.reconcileStalePendingOrders();

        // Must NOT finalize CANCELLED because outcome is uncertain
        verify(orderRepository, never()).finalizeCancelledOrder(anyLong(), any(), any(), anyString(), any());
    }
}
