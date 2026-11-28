package com.ecommerce.orderservice.controller;

import java.util.List;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.ecommerce.orderservice.dto.OrderRequest;
import com.ecommerce.orderservice.dto.OrderResponse;
import com.ecommerce.orderservice.entity.OrderStatus;
import com.ecommerce.orderservice.exception.OrderProcessingException;
import com.ecommerce.orderservice.service.OrderService;

import jakarta.validation.Valid;

@RestController
@RequestMapping("/api/orders")
public class OrderController {

    private final OrderService orderService;

    public OrderController(OrderService orderService) {
        this.orderService = orderService;
    }

    // Place new order with mandatory Idempotency-Key and authenticated user identity
    @PostMapping
    public ResponseEntity<OrderResponse> placeOrder(
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @RequestHeader(value = "X-User-Id", required = false) String userIdHeader,
            @RequestHeader(value = "X-User-Role", required = false) String userRoleHeader,
            @Valid @RequestBody OrderRequest request) {

        if (idempotencyKey == null || idempotencyKey.trim().isEmpty()) {
            throw new OrderProcessingException(
                    "Missing or blank Idempotency-Key header. Client must supply an idempotency key to prevent duplicate orders.",
                    400
            );
        }

        Long userId = parseAndValidateUserId(userIdHeader);
        validateUserRole(userRoleHeader);

        OrderResponse response = orderService.placeOrder(userId, idempotencyKey, request);
        HttpStatus status = (response.getStatus() == OrderStatus.PLACED) ? HttpStatus.CREATED : HttpStatus.OK;
        return new ResponseEntity<>(response, status);
    }

    // Get orders: USER receives only their own orders; ADMIN receives all orders
    @GetMapping
    public ResponseEntity<List<OrderResponse>> getAllOrders(
            @RequestHeader(value = "X-User-Id", required = false) String userIdHeader,
            @RequestHeader(value = "X-User-Role", required = false) String userRoleHeader) {

        Long userId = parseAndValidateUserId(userIdHeader);
        String userRole = validateUserRole(userRoleHeader);

        List<OrderResponse> orders = orderService.getAllOrders(userId, userRole);
        return ResponseEntity.ok(orders);
    }

    // Get order by ID with ownership enforcement
    @GetMapping("/{orderId}")
    public ResponseEntity<OrderResponse> getOrderById(
            @PathVariable Long orderId,
            @RequestHeader(value = "X-User-Id", required = false) String userIdHeader,
            @RequestHeader(value = "X-User-Role", required = false) String userRoleHeader) {

        Long userId = parseAndValidateUserId(userIdHeader);
        String userRole = validateUserRole(userRoleHeader);

        OrderResponse order = orderService.getOrderById(orderId, userId, userRole);
        return ResponseEntity.ok(order);
    }

    private Long parseAndValidateUserId(String userIdHeader) {
        if (userIdHeader == null || userIdHeader.trim().isEmpty()) {
            throw new OrderProcessingException("Missing or invalid X-User-Id header", 401);
        }
        try {
            Long userId = Long.parseLong(userIdHeader.trim());
            if (userId <= 0) {
                throw new OrderProcessingException("Missing or invalid X-User-Id header", 401);
            }
            return userId;
        } catch (NumberFormatException e) {
            throw new OrderProcessingException("Missing or invalid X-User-Id header", 401);
        }
    }

    private String validateUserRole(String userRoleHeader) {
        if (userRoleHeader == null || userRoleHeader.trim().isEmpty()) {
            throw new OrderProcessingException("Missing or invalid X-User-Role header", 401);
        }
        String role = userRoleHeader.trim();
        if (!role.equalsIgnoreCase("ADMIN") && !role.equalsIgnoreCase("USER")) {
            throw new OrderProcessingException("Missing or invalid X-User-Role header: role not supported", 401);
        }
        return role;
    }
}
