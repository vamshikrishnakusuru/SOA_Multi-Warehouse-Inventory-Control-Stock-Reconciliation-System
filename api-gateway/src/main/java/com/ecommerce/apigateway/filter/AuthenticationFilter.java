package com.ecommerce.apigateway.filter;

import java.nio.charset.StandardCharsets;

import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.core.Ordered;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.http.server.reactive.ServerHttpResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;

import com.ecommerce.apigateway.config.JwtUtil;

import reactor.core.publisher.Mono;

@Component
public class AuthenticationFilter implements GlobalFilter, Ordered {

    private static final Logger log = LoggerFactory.getLogger(AuthenticationFilter.class);

    private static final Set<String> SUPPORTED_ROLES = Set.of("ADMIN", "USER");

    private final RouteValidator routeValidator;
    private final JwtUtil jwtUtil;
    private final String gatewayKey;

    public AuthenticationFilter(
            RouteValidator routeValidator,
            JwtUtil jwtUtil,
            @Value("${internal.gateway.key}") String gatewayKey) {
        this.routeValidator = routeValidator;
        this.jwtUtil = jwtUtil;
        this.gatewayKey = gatewayKey;
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        ServerHttpRequest request = exchange.getRequest();

        // Step 1: Strip spoofed/client-supplied identity and internal gateway headers before processing
        ServerHttpRequest.Builder requestBuilder = request.mutate()
                .headers(headers -> {
                    headers.remove("X-User-Id");
                    headers.remove("X-User-Name");
                    headers.remove("X-User-Role");
                    headers.remove("X-Gateway-Key");
                });

        // Step 2: Allow open public endpoints without token (forward with stripped headers + trusted gateway key)
        if (!routeValidator.isSecured(request)) {
            ServerHttpRequest publicRequest = requestBuilder
                    .header("X-Gateway-Key", gatewayKey)
                    .build();
            return chain.filter(exchange.mutate().request(publicRequest).build());
        }

        // Step 3: Validate presence of Authorization Bearer header
        String authHeader = request.getHeaders().getFirst(HttpHeaders.AUTHORIZATION);
        if (authHeader == null || !authHeader.startsWith("Bearer ")) {
            log.warn("Missing or invalid Authorization header for request to: {}", request.getURI().getPath());
            return onError(exchange, "Missing or invalid Authorization header", HttpStatus.UNAUTHORIZED);
        }

        String token = authHeader.substring(7);

        // Step 4: Validate token signature and expiration
        if (!jwtUtil.isTokenValid(token)) {
            log.warn("Invalid or expired JWT token for request to: {}", request.getURI().getPath());
            return onError(exchange, "Invalid or expired JWT token", HttpStatus.UNAUTHORIZED);
        }

        // Step 5: Extract and validate required claims
        String username = jwtUtil.extractUsername(token);
        String role = jwtUtil.extractRole(token);
        Long userId = jwtUtil.extractUserId(token);

        if (userId == null || userId <= 0 || username == null || username.isBlank() || role == null) {
            log.warn("Token missing required identity claims (userId={}, username={}, role={})", userId, username, role);
            return onError(exchange, "Invalid or missing token claims", HttpStatus.UNAUTHORIZED);
        }

        String normalizedRole = role.toUpperCase();
        if (!SUPPORTED_ROLES.contains(normalizedRole)) {
            log.warn("Token contains unsupported role: '{}'", role);
            return onError(exchange, "Unsupported user role: " + role, HttpStatus.UNAUTHORIZED);
        }

        String path = request.getURI().getPath();
        HttpMethod method = request.getMethod();

        // Step 6: Enforce Role-Based Authorization
        boolean isAdmin = "ADMIN".equalsIgnoreCase(normalizedRole);

        // Product Catalog: modifying operations (POST, PUT, DELETE) require ADMIN role
        if (path.startsWith("/api/products") && !HttpMethod.GET.equals(method)) {
            if (!isAdmin) {
                log.warn("Access denied: User '{}' with role '{}' attempted {} {}", username, role, method, path);
                return onError(exchange, "Access denied: ADMIN role required to manage products", HttpStatus.FORBIDDEN);
            }
        }

        // Inventory: adding/modifying stock via POST /api/inventory requires ADMIN role
        if ("/api/inventory".equals(path) && HttpMethod.POST.equals(method)) {
            if (!isAdmin) {
                log.warn("Access denied: User '{}' with role '{}' attempted to modify inventory", username, role);
                return onError(exchange, "Access denied: ADMIN role required to modify inventory", HttpStatus.FORBIDDEN);
            }
        }

        // Step 7: Inject verified identity headers and trusted internal gateway key downstream
        ServerHttpRequest mutatedRequest = requestBuilder
                .header("X-User-Id", String.valueOf(userId))
                .header("X-User-Name", username)
                .header("X-User-Role", normalizedRole)
                .header("X-Gateway-Key", gatewayKey)
                .build();

        return chain.filter(exchange.mutate().request(mutatedRequest).build());
    }

    private Mono<Void> onError(ServerWebExchange exchange, String errorMessage, HttpStatus httpStatus) {
        ServerHttpResponse response = exchange.getResponse();
        response.setStatusCode(httpStatus);
        response.getHeaders().setContentType(MediaType.APPLICATION_JSON);
        byte[] bytes = ("{\"error\":\"" + errorMessage + "\"}").getBytes(StandardCharsets.UTF_8);
        DataBuffer buffer = response.bufferFactory().wrap(bytes);
        return response.writeWith(Mono.just(buffer));
    }

    @Override
    public int getOrder() {
        return -1; // Execute before routing filters
    }
}
