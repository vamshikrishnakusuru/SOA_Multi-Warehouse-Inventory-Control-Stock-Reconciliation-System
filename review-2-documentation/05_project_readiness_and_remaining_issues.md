# OmniStock Retail (PS017) – Project Readiness & Remaining Issues

This document categorizes the current project status across implemented features, automated test verification, live runtime verification requirements, and prioritized pre-review fixes.

---

## 1. Feature Status Matrix

### Category A: Fully Implemented & Automated Test Verified (80/80 Passing)
These capabilities have full source code implementations and automated tests passing in Maven (`mvn test`):

| Component | Feature | Test Verification | Source Reference |
|---|---|---|---|
| `discovery-server` | Standalone Eureka Server | `DiscoveryServerApplicationTests` | [DiscoveryServerApplication.java](file:///c:/Users/hi/Desktop/Ecommerce-microservices/discovery-server/src/main/java/com/ecommerce/discoveryserver/DiscoveryServerApplication.java) |
| `auth-service` | User registration & BCrypt hashing | `AuthServiceTest` (5 tests) | [AuthService.java](file:///c:/Users/hi/Desktop/Ecommerce-microservices/auth-service/src/main/java/com/ecommerce/authservice/service/AuthService.java) |
| `auth-service` | Stateless JWT issuance (HS256, 1hr) | `AuthServiceTest` | [JwtService.java](file:///c:/Users/hi/Desktop/Ecommerce-microservices/auth-service/src/main/java/com/ecommerce/authservice/security/JwtService.java) |
| `api-gateway` | Token validation & tampering defense | `AuthenticationFilterTest` (18 tests)| [AuthenticationFilter.java](file:///c:/Users/hi/Desktop/Ecommerce-microservices/api-gateway/src/main/java/com/ecommerce/apigateway/filter/AuthenticationFilter.java) |
| `api-gateway` | Header sanitization & spoofing defense| `AuthenticationFilterTest` | [AuthenticationFilter.java](file:///c:/Users/hi/Desktop/Ecommerce-microservices/api-gateway/src/main/java/com/ecommerce/apigateway/filter/AuthenticationFilter.java#L53-L58) |
| `product-service` | Complete Product CRUD | `ProductServiceTest` (11 tests) | [ProductService.java](file:///c:/Users/hi/Desktop/Ecommerce-microservices/product-service/src/main/java/com/ecommerce/productservice/service/ProductService.java) |
| `product-service` | Response port stamping for LB | `InstancePortFilter` | [InstancePortFilter.java](file:///c:/Users/hi/Desktop/Ecommerce-microservices/product-service/src/main/java/com/ecommerce/productservice/config/InstancePortFilter.java) |
| `inventory-service` | Multi-warehouse stock tracking | `InventoryServiceTest` (17 tests) | [InventoryService.java](file:///c:/Users/hi/Desktop/Ecommerce-microservices/inventory-service/src/main/java/com/ecommerce/inventoryservice/service/InventoryService.java) |
| `inventory-service` | Atomic conditional reduction query | `InventoryConcurrencyTest` (H2 multithreaded) | [InventoryRepository.java](file:///c:/Users/hi/Desktop/Ecommerce-microservices/inventory-service/src/main/java/com/ecommerce/inventoryservice/repository/InventoryRepository.java) |
| `inventory-service` | Idempotency log with DB uniqueness | `InventoryConcurrencyTest` | [InventoryIdempotencyLogRepository.java](file:///c:/Users/hi/Desktop/Ecommerce-microservices/inventory-service/src/main/java/com/ecommerce/inventoryservice/repository/InventoryIdempotencyLogRepository.java) |
| `order-service` | 3-Phase Saga orchestration | `OrderIntegrationTest` (28 tests) | [OrderService.java](file:///c:/Users/hi/Desktop/Ecommerce-microservices/order-service/src/main/java/com/ecommerce/orderservice/service/OrderService.java) |
| `order-service` | Placement lease & timeout UNKNOWN | `OrderIntegrationTest` | [OrderService.java](file:///c:/Users/hi/Desktop/Ecommerce-microservices/order-service/src/main/java/com/ecommerce/orderservice/service/OrderService.java#L138-L142) |
| `order-service` | Order ownership & role access | `OrderServiceTest` | [OrderService.java](file:///c:/Users/hi/Desktop/Ecommerce-microservices/order-service/src/main/java/com/ecommerce/orderservice/service/OrderService.java#L212-L245) |

---

### Category B: Implemented but Requires Live Runtime Verification
These features operate in code and have unit/integration tests, but require live end-to-end execution across all 7 running processes in Windows:

1. **Live Gateway Traffic Routing (Port 8080):**
   - Routing requests through Gateway to downstream services (`/api/auth/**`, `/api/products/**`, `/api/inventory/**`, `/api/orders/**`) is currently blocked by the route service ID case mismatch in `application.yml` (detailed in Category C).
2. **Dual-Instance Round-Robin Load Balancing:**
   - Code is complete (`InstancePortFilter.java`). Needs 20 live requests through Gateway to record and chart the ratio between ports 8081 and 8085.
3. **Live Cross-Service Saga Execution:**
   - Order Service calling running Inventory Service (port 8083), which in turn validates against running Product Service (port 8081/8085), verifying actual PostgreSQL rows in `ecommerce_order_db` and `ecommerce_inventory_db`.

---

## 2. Prioritized List of Remaining Issues

The following two issues must be addressed before entering the final Review 2 evaluation:

### Priority 1: Align API Gateway Route Service ID Casing (Blocker for Gateway Demos)
- **File:** `api-gateway/src/main/resources/application.yml` (lines 13–29)
- **Current Defect:**
  ```yaml
        routes:
          - id: auth-service
            uri: lb://AUTH-SERVICE
            predicates:
              - Path=/api/auth/**
          - id: product-service
            uri: lb://PRODUCT-SERVICE
  ```
  Because `spring.cloud.gateway.discovery.locator.lower-case-service-id: true` is configured, Spring Cloud LoadBalancer registers discovery instances under lowercase names (`auth-service`, `product-service`). When a client requests `http://localhost:8080/api/auth/register` or `http://localhost:8080/api/products`, LoadBalancer looks for uppercase `"AUTH-SERVICE"`, finds 0 instances, and throws `ResponseStatusException(NOT_FOUND)`, returning `404 Not Found`.
- **Proposed Correction:** Update the route URIs to lowercase `lb://auth-service`, `lb://product-service`, `lb://inventory-service`, and `lb://order-service`.
- **Status:** Documented; waiting for user approval before modifying `application.yml`.

### Priority 2: Sanitize Role Assignment in Public Registration (High Security Concern)
- **File:** `auth-service/src/main/java/com/ecommerce/authservice/service/AuthService.java` (lines 37–39)
- **Current Defect:**
  ```java
  if (user.getRole() == null || user.getRole().isBlank()) {
      user.setRole("USER");
  }
  ```
  An external attacker can pass `"role": "ADMIN"` in the registration payload and immediately gain full administrative privileges.
- **Proposed Correction:** Ensure public registration unconditionally sets `user.setRole("USER")`.
- **Status:** Documented; waiting for user approval before modifying `AuthService.java`.

---

## 3. Review 2 Final Readiness Checklist

- [x] All 6 microservice Maven projects compile cleanly.
- [x] All 80 automated unit, service, and integration tests pass with zero failures.
- [x] Database-per-service pattern established across 4 PostgreSQL databases.
- [x] HS256 JWT authentication and stateless security configured.
- [x] 3-Phase Saga pattern with placement lease and stable idempotency keys implemented in Order Service.
- [x] Actuator endpoints hardened (`health,info`, details hidden).
- [x] Postman collection created and parameterized for Review 2 demonstration.
- [x] Faculty viva question bank and architecture workflows compiled.
- [ ] **Pending Approval:** Apply Gateway route URI lowercase correction in `api-gateway/application.yml`.
- [ ] **Pending Approval:** Apply role sanitization in `auth-service/service/AuthService.java`.
- [ ] **Pending Approval:** Launch all 6 microservices (7 instances) and run live end-to-end integration suite through Gateway.
