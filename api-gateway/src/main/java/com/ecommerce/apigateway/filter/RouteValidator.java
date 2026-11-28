package com.ecommerce.apigateway.filter;

import java.util.function.Predicate;

import org.springframework.http.HttpMethod;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.stereotype.Component;

@Component
public class RouteValidator {

    public boolean isSecured(ServerHttpRequest request) {
        String path = request.getURI().getPath();
        HttpMethod method = request.getMethod();

        // 1. Strictly allow POST for user registration and authentication
        if (HttpMethod.POST.equals(method)) {
            if ("/api/auth/register".equals(path) || "/api/auth/login".equals(path)) {
                return false;
            }
        }

        // 2. Strictly allow GET for local actuator health and info endpoints
        if (HttpMethod.GET.equals(method)) {
            if ("/actuator/health".equals(path) || path.startsWith("/actuator/health/")
                    || "/actuator/info".equals(path) || path.startsWith("/actuator/info/")) {
                return false;
            }
        }

        // 3. Allow Eureka discovery dashboard / assets if routed
        if (path.startsWith("/eureka")) {
            return false;
        }

        // All other paths and methods require JWT authentication
        return true;
    }

    public final Predicate<ServerHttpRequest> isSecured = this::isSecured;
}
