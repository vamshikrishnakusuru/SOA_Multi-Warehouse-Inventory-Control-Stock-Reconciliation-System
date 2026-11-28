package com.ecommerce.productservice.config;

import java.io.IOException;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

@Component
public class GatewaySecurityFilter extends OncePerRequestFilter {

    private final String expectedGatewayKey;

    public GatewaySecurityFilter(@Value("${internal.gateway.key:${INTERNAL_GATEWAY_KEY:}}") String expectedGatewayKey) {
        this.expectedGatewayKey = expectedGatewayKey;
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain) throws ServletException, IOException {

        String path = request.getRequestURI();
        // Permit Actuator endpoints for Eureka health checks
        if (path.startsWith("/actuator")) {
            filterChain.doFilter(request, response);
            return;
        }

        // If no secret configured (e.g. mock test environment), permit
        if (expectedGatewayKey == null || expectedGatewayKey.isBlank()) {
            filterChain.doFilter(request, response);
            return;
        }

        String incomingKey = request.getHeader("X-Gateway-Key");
        if (incomingKey != null && incomingKey.equals(expectedGatewayKey)) {
            // Defense-in-depth: verify ADMIN role for mutating operations
            String userRole = request.getHeader("X-User-Role");
            if (path.startsWith("/api/products") && !request.getMethod().equalsIgnoreCase("GET")) {
                if (userRole != null && !userRole.equalsIgnoreCase("ADMIN")) {
                    response.setStatus(HttpStatus.FORBIDDEN.value());
                    response.setContentType(MediaType.APPLICATION_JSON_VALUE);
                    response.getWriter().write("{\"error\": \"Forbidden: ADMIN role required to modify products.\"}");
                    return;
                }
            }
            filterChain.doFilter(request, response);
            return;
        }

        response.setStatus(HttpStatus.UNAUTHORIZED.value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.getWriter().write("{\"error\": \"Unauthorized: Direct access forbidden. Requests must originate through API Gateway.\"}");
    }
}
