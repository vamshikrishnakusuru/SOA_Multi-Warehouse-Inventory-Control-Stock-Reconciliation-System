package com.ecommerce.orderservice.service;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.ecommerce.orderservice.client.InventoryClient;
import com.ecommerce.orderservice.dto.OrderRequest;
import com.ecommerce.orderservice.dto.OrderResponse;
import com.ecommerce.orderservice.dto.StockCompensateResponse;
import com.ecommerce.orderservice.entity.Order;
import com.ecommerce.orderservice.entity.OrderStatus;
import com.ecommerce.orderservice.exception.OrderAccessDeniedException;
import com.ecommerce.orderservice.exception.OrderProcessingException;
import com.ecommerce.orderservice.exception.ResourceNotFoundException;
import com.ecommerce.orderservice.repository.OrderRepository;

@Service
public class OrderService {

    private static final Logger log = LoggerFactory.getLogger(OrderService.class);

    private final OrderRepository orderRepository;
    private final InventoryClient inventoryClient;
    private final TransactionTemplate transactionTemplate;

    @Autowired
    public OrderService(OrderRepository orderRepository, InventoryClient inventoryClient, PlatformTransactionManager transactionManager) {
        this.orderRepository = orderRepository;
        this.inventoryClient = inventoryClient;
        this.transactionTemplate = transactionManager != null ? new TransactionTemplate(transactionManager) : null;
    }

    public OrderService(OrderRepository orderRepository, InventoryClient inventoryClient) {
        this(orderRepository, inventoryClient, null);
    }

    private <T> T executeInTransaction(Supplier<T> action) {
        if (transactionTemplate != null) {
            return transactionTemplate.execute(status -> action.get());
        } else {
            return action.get();
        }
    }

    private void executeInTransaction(Runnable action) {
        if (transactionTemplate != null) {
            transactionTemplate.executeWithoutResult(status -> action.run());
        } else {
            action.run();
        }
    }

    // Coordinated 3-Phase Saga workflow with active placement lease and mandatory idempotency key
    public OrderResponse placeOrder(Long userId, String idempotencyKey, OrderRequest request) {
        if (idempotencyKey == null || idempotencyKey.trim().isEmpty()) {
            throw new OrderProcessingException(
                    "Missing or blank Idempotency-Key header. Client must supply an idempotency key to prevent duplicate orders.",
                    400
            );
        }

        // Fast-path lookup for duplicate idempotency key
        var existingOpt = orderRepository.findByIdempotencyKey(idempotencyKey);
        if (existingOpt.isPresent()) {
            Order existing = existingOpt.get();
            validatePayloadMatch(existing, request, idempotencyKey);

            if (existing.getStatus() == OrderStatus.PENDING) {
                log.info("Duplicate request for in-flight PENDING order {}. Returning current status without deducting stock.", existing.getOrderId());
                return mapToResponse(existing);
            }
            log.info("Duplicate request for existing order {} with status {}. Returning cached response.", existing.getOrderId(), existing.getStatus());
            return mapToResponse(existing);
        }

        // Phase A: Local Transaction 1 - Pre-persist intent with active 60s placement lease and stable compensation key
        final String placementToken = "placement-" + UUID.randomUUID();
        final LocalDateTime placementExpiresAt = LocalDateTime.now().plusSeconds(60);
        final String reductionKey = "order-reduce-" + UUID.randomUUID();
        final String compensationKey = "order-comp-" + UUID.randomUUID();

        Order pendingOrder;
        try {
            pendingOrder = executeInTransaction(() -> {
                Order order = new Order(
                        userId,
                        request.getProductId(),
                        request.getWarehouseId(),
                        request.getQuantity(),
                        OrderStatus.PENDING,
                        idempotencyKey,
                        reductionKey,
                        compensationKey,
                        placementToken,
                        placementExpiresAt,
                        LocalDateTime.now(),
                        LocalDateTime.now()
                );
                return orderRepository.saveAndFlush(order);
            });
        } catch (DataIntegrityViolationException ex) {
            // Concurrent duplicate request race condition: unique constraint on idempotency_key triggered
            log.warn("Concurrent duplicate order insert detected for key {}. Querying committed order...", idempotencyKey);
            Order committed = orderRepository.findByIdempotencyKey(idempotencyKey)
                    .orElseThrow(() -> new OrderProcessingException("Concurrent order processing failed for key: " + idempotencyKey, 500));
            validatePayloadMatch(committed, request, idempotencyKey);
            return mapToResponse(committed);
        }

        log.info("Phase A completed: Order {} pre-persisted with PENDING status and 60s lease (owner: {})",
                pendingOrder.getOrderId(), placementToken);

        // Phase B: Non-Transactional Remote Stock Operation (Zero DB transactions or locks held)
        try {
            inventoryClient.reduceStock(
                    request.getProductId(),
                    request.getWarehouseId(),
                    request.getQuantity(),
                    pendingOrder.getReductionKey()
            );
            log.info("Phase B completed: Inventory reduced successfully for order {} with reductionKey {}",
                    pendingOrder.getOrderId(), pendingOrder.getReductionKey());

        } catch (OrderProcessingException e) {
            if (e.getStatusCode() == 504) {
                // Timeout / Network uncertainty: treat outcome as UNKNOWN, keep PENDING for reconciliation
                log.warn("Phase B timeout for order {}. Outcome UNKNOWN, order remains PENDING for reconciliation.", pendingOrder.getOrderId());
                throw e;
            } else {
                // Definite failure (e.g. 409 Insufficient Stock, 404 Not Found)
                log.warn("Phase B failed definitively for order {}: status {}", pendingOrder.getOrderId(), e.getStatusCode());
                executeInTransaction(() -> {
                    orderRepository.finalizeOrder(
                            pendingOrder.getOrderId(),
                            OrderStatus.PENDING,
                            OrderStatus.FAILED,
                            placementToken,
                            LocalDateTime.now()
                    );
                });
                throw e;
            }
        }

        // Phase C: Local Transaction 2 - State Finalization with Lease Ownership Verification
        final Long orderId = pendingOrder.getOrderId();
        int updated = executeInTransaction(() ->
                orderRepository.finalizeOrder(
                        orderId,
                        OrderStatus.PENDING,
                        OrderStatus.PLACED,
                        placementToken,
                        LocalDateTime.now()
                )
        );

        if (updated == 1) {
            pendingOrder.setStatus(OrderStatus.PLACED);
            log.info("Phase C completed: Order {} finalized to PLACED", orderId);
            return mapToResponse(pendingOrder);
        } else {
            // Dual-guard safety: placement lost lease to recovery during extreme delay, but remote reduction succeeded
            log.error("CRITICAL: Order {} lost placement lease in Phase C! Triggering compensating transaction with stable key: {}",
                    orderId, pendingOrder.getCompensationKey());
            inventoryClient.compensateStock(
                    request.getProductId(),
                    request.getWarehouseId(),
                    request.getQuantity(),
                    pendingOrder.getCompensationKey(),
                    pendingOrder.getReductionKey()
            );
            throw new OrderProcessingException(
                    "Order placement lease expired and was reconciled. Deducted stock has been compensated.",
                    409
            );
        }
    }

    // Backward-compatible overload for legacy test support
    public OrderResponse placeOrder(OrderRequest request) {
        String defaultKey = "legacy-order-" + UUID.randomUUID();
        return placeOrder(1L, defaultKey, request);
    }

    private void validatePayloadMatch(Order existing, OrderRequest request, String idempotencyKey) {
        boolean match = Objects.equals(existing.getProductId(), request.getProductId())
                && Objects.equals(existing.getWarehouseId(), request.getWarehouseId())
                && Objects.equals(existing.getQuantity(), request.getQuantity());

        if (!match) {
            throw new OrderProcessingException(
                    "Idempotency conflict: Request payload does not match original order for key: " + idempotencyKey,
                    409
            );
        }
    }

    // Retrieve orders with role-based access control
    public List<OrderResponse> getAllOrders(Long userId, String userRole) {
        if (userRole != null && userRole.equalsIgnoreCase("ADMIN")) {
            return orderRepository.findAll().stream()
                    .map(this::mapToResponse)
                    .collect(Collectors.toList());
        }
        return orderRepository.findByUserId(userId).stream()
                .map(this::mapToResponse)
                .collect(Collectors.toList());
    }

    public List<OrderResponse> getAllOrders() {
        return orderRepository.findAll().stream()
                .map(this::mapToResponse)
                .collect(Collectors.toList());
    }

    // Retrieve order by ID with ownership enforcement
    public OrderResponse getOrderById(Long orderId, Long userId, String userRole) {
        Order order = orderRepository.findById(orderId)
                .orElseThrow(() -> new ResourceNotFoundException("Order not found with id: " + orderId));

        if (userRole != null && userRole.equalsIgnoreCase("ADMIN")) {
            return mapToResponse(order);
        }

        if (order.getUserId().equals(userId)) {
            return mapToResponse(order);
        }

        throw new OrderAccessDeniedException("Access denied: You do not have permission to view this order");
    }

    public OrderResponse getOrderById(Long orderId) {
        Order order = orderRepository.findById(orderId)
                .orElseThrow(() -> new ResourceNotFoundException("Order not found with id: " + orderId));
        return mapToResponse(order);
    }

    // Background Recovery Scheduler: Reconcile stale PENDING orders whose lease expired
    @Scheduled(fixedDelay = 60000)
    public void reconcileStalePendingOrders() {
        LocalDateTime now = LocalDateTime.now();
        List<Order> staleOrders = orderRepository.findStaleOrders(OrderStatus.PENDING, now);
        if (staleOrders.isEmpty()) {
            return;
        }

        log.info("Found {} stale PENDING orders eligible for recovery", staleOrders.size());
        for (Order staleOrder : staleOrders) {
            final String recoveryToken = "recovery-" + UUID.randomUUID();
            final LocalDateTime recoveryExpiresAt = LocalDateTime.now().plusSeconds(60);

            int claimed = executeInTransaction(() ->
                    orderRepository.claimLease(
                            staleOrder.getOrderId(),
                            OrderStatus.PENDING,
                            recoveryToken,
                            recoveryExpiresAt,
                            LocalDateTime.now()
                    )
            );

            if (claimed == 0) {
                log.info("Order {} lease claim lost to another worker", staleOrder.getOrderId());
                continue;
            }

            try {
                // Compensate using stable compensation key and original reduction key
                StockCompensateResponse resp = inventoryClient.compensateStock(
                        staleOrder.getProductId(),
                        staleOrder.getWarehouseId(),
                        staleOrder.getQuantity(),
                        staleOrder.getCompensationKey(),
                        staleOrder.getReductionKey()
                );

                if (resp.isSuccess() || "COMPENSATED".equalsIgnoreCase(resp.getStatus())
                        || (resp.getMessage() != null && resp.getMessage().contains("No prior successful reduction found"))) {
                    executeInTransaction(() -> {
                        orderRepository.finalizeCancelledOrder(
                                staleOrder.getOrderId(),
                                OrderStatus.PENDING,
                                OrderStatus.CANCELLED,
                                recoveryToken,
                                LocalDateTime.now()
                        );
                    });
                    log.info("Order {} successfully reconciled and marked CANCELLED", staleOrder.getOrderId());
                }
            } catch (Exception e) {
                log.warn("Recovery reconciliation deferred for order {}: {}. Will retry in next cycle.",
                        staleOrder.getOrderId(), e.getMessage());
                // Outcome uncertain: do not finalize CANCELLED, lease will expire and be retried
            }
        }
    }

    private OrderResponse mapToResponse(Order order) {
        return new OrderResponse(
                order.getOrderId(),
                order.getUserId(),
                order.getProductId(),
                order.getWarehouseId(),
                order.getQuantity(),
                order.getStatus(),
                order.getIdempotencyKey(),
                order.getCreatedAt()
        );
    }
}
