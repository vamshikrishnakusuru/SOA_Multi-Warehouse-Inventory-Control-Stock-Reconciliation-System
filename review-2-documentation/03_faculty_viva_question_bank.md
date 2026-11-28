# OmniStock Retail (PS017) – Faculty Viva Question Bank & Answers

**Target Audience:** B.Tech Computer Science / Information Technology Students preparing for Review 2  
**Purpose:** Prepare students to confidently explain complex architectural and code-level decisions to faculty examiners.

---

## Category 1: Architecture & Microservices Design Principles

### Q1. Why did you choose the "Database-per-Service" pattern instead of a shared database?
**Answer:**  
In microservices, sharing a database creates tight coupling at the data layer, which defeats the purpose of microservices:
1. **Schema Autonomy:** If Product Service modifies its schema, Inventory Service or Order Service are unaffected because they communicate via stable REST contracts, not direct SQL queries.
2. **Blast Radius & Resilience:** If the Order database experiences a deadlock, high connection pool saturation, or maintenance downtime, the Auth and Product catalogs remain fully online.
3. **Independent Scalability:** Read-heavy services (like Product Catalog) can use read replicas or different indexing strategies without affecting transaction-heavy databases (like Orders and Inventory).
*Source Evidence:* Configured in each service's `application.properties` with separate database URLs (`ecommerce_auth_db`, `ecommerce_product_db`, `ecommerce_inventory_db`, `ecommerce_order_db`).

### Q2. How does Service Discovery work with Netflix Eureka in your application?
**Answer:**  
Service Discovery eliminates hardcoded IP addresses and ports:
1. When downstream microservices start, they register their network coordinates (e.g., `192.168.1.25:8083`) with Eureka Server running on port 8761 under their logical application name (`INVENTORY-SERVICE`).
2. They send periodic heartbeats (every 30 seconds) to maintain their registration status.
3. When `order-service` calls `http://inventory-service/api/inventory/reduce`, Spring Cloud LoadBalancer intercepts the virtual hostname `inventory-service`, looks up the healthy registered instances from Eureka, and directs the HTTP request to the active instance.
*Source Evidence:* `discovery-server/application.properties`, `@EnableEurekaServer`, `@EnableDiscoveryClient`.

### Q3. Why did you use Spring Cloud Gateway instead of Netflix Zuul or an NGINX reverse proxy?
**Answer:**  
1. Netflix Zuul 1.x is a blocking, thread-per-request servlet container architecture. Spring Cloud Gateway is built on **Project Reactor and Netty (WebFlux)**, which is non-blocking and reactive. It can handle thousands of concurrent client connections with very few worker threads and low memory footprint.
2. Spring Cloud Gateway natively integrates with Spring Cloud Discovery and Spring Cloud LoadBalancer (`lb://` URI scheme), allowing automated route resolution based on Eureka metadata.
*Source Evidence:* `api-gateway/pom.xml` (`spring-cloud-starter-gateway-server-webflux`), `AuthenticationFilter.java` (implements `GlobalFilter`).

---

## Category 2: Security, JWT & Role-Based Access Control

### Q4. Which exact cryptographic algorithm is used to sign your JWTs? Why?
**Answer:**  
The algorithm implemented in the codebase is **`HS256` (HMAC using SHA-256)**:
- It is instantiated via `Keys.hmacShaKeyFor(secretKeyString.getBytes(StandardCharsets.UTF_8))` in `JwtService.java` (line 23) and `JwtUtil.java` (line 20).
- `HS256` is a symmetric signing algorithm where the secret key is shared between `auth-service` (the token generator) and `api-gateway` (the token verifier). Because both services run within our private backend perimeter, symmetric signing provides maximum performance (microsecond verification speed) without the asymmetric RSA/ECDSA key pair overhead.
*Source Evidence:* `auth-service/JwtService.java` line 23, `api-gateway/JwtUtil.java` line 20.

### Q5. What claims are embedded inside the JWT payload?
**Answer:**  
The token payload contains:
1. `sub` (Subject): The username of the authenticated user.
2. `userId`: The numeric database ID (Long) used downstream for order ownership.
3. `role`: The user authorization role (`USER` or `ADMIN`).
4. `iat`: The issued-at epoch timestamp.
5. `exp`: The expiration epoch timestamp (configured for 1 hour = 3,600,000 ms).
*Source Evidence:* `JwtService.java` lines 31–41.

### Q6. How does your system prevent HTTP header spoofing (e.g., an attacker injecting `X-User-Role: ADMIN`)?
**Answer:**  
We implement a two-step sanitization and injection mechanism inside `AuthenticationFilter.java` (lines 53–58):
1. **Sanitization:** As soon as an incoming request enters the Gateway, before any authentication logic executes, the Gateway mutates the request headers and removes all client-supplied identity headers:
   `headers.remove("X-User-Id")`, `headers.remove("X-User-Name")`, `headers.remove("X-User-Role")`, and `headers.remove("X-Gateway-Key")`.
2. **Cryptographic Extraction:** The Gateway parses the verified JWT signature.
3. **Downstream Injection:** The Gateway injects the claims cryptographically extracted from the validated token. Downstream microservices only trust headers injected by the Gateway.
*Source Evidence:* `api-gateway/AuthenticationFilter.java` lines 53–58 and lines 122–127.

### Q7. What prevents a user from bypassing the API Gateway and calling Product Service or Inventory Service directly?
**Answer:**  
We implement **Internal Gateway Key Verification** (Defense-in-Depth):
1. The Gateway holds a shared secret configured in `${INTERNAL_GATEWAY_KEY}`.
2. When the Gateway routes a request downstream, it appends `X-Gateway-Key: <SECRET>` to the internal request.
3. Each business service runs a `GatewaySecurityFilter` (e.g. `product-service/config/GatewaySecurityFilter.java`, lines 44–63).
4. If an external client attempts to connect directly to `http://localhost:8081/api/products`, the request lacks the valid `X-Gateway-Key` and the filter rejects the request with **`401 Unauthorized`**.
*Source Evidence:* `product-service/config/GatewaySecurityFilter.java`, `inventory-service/config/GatewaySecurityFilter.java`, `order-service/config/GatewaySecurityFilter.java`.

### Q8. What flaw did the audit discover in the current registration endpoint? How should it be resolved?
**Answer:**  
In `AuthService.java` (lines 37–39), the registration logic checks:
```java
if (user.getRole() == null || user.getRole().isBlank()) {
    user.setRole("USER");
}
```
If an unauthenticated client sends `{"username":"hacker", "password":"...", "role":"ADMIN"}` in `POST /api/auth/register`, the role is not sanitized and the user is saved as an `ADMIN`.  
*Resolution:* Public registration must unconditionally force `user.setRole("USER")`. Any `ADMIN` accounts must be seeded via database migration scripts or an internal admin provisioning interface.
*Source Evidence:* `auth-service/service/AuthService.java` lines 37–39.

---

## Category 3: Distributed Transactions, Saga Pattern & Idempotency

### Q9. Why did you use the Saga pattern instead of Two-Phase Commit (2PC / XA Transactions)?
**Answer:**  
1. **No Shared Database / Coordinator:** 2PC requires an XA transaction manager across multiple databases. In modern cloud-native architectures, microservices run independent databases and network boundaries where distributed locks are brittle.
2. **Locking & Latency:** 2PC holds database row locks across network boundaries during the prepare and commit phases. If a network delay occurs, all database rows remain locked, causing massive thread pool exhaustion.
3. **Eventual Consistency:** The Saga pattern coordinates local transactions across services. Each service executes its own local ACID transaction. If a subsequent step fails, compensating transactions are executed to restore consistency without locking resources across network calls.
*Source Evidence:* `order-service/service/OrderService.java`.

### Q10. Explain the 3-Phase Saga implemented in `OrderService.java`.
**Answer:**  
In `OrderService.java` (lines 89–189):
- **Phase A (Local Transaction 1):** The order intent is pre-persisted into `ecommerce_order_db` with `PENDING` status, a 60-second placement lease (`placementExpiresAt`), a stable reduction key (`order-reduce-<uuid>`), and a stable compensation key (`order-comp-<uuid>`). If duplicate submission occurs, the unique constraint on `idempotency_key` prevents double-creation.
- **Phase B (Remote Inventory Reduction):** The service calls `inventoryClient.reduceStock()` over HTTP. **Crucially, this HTTP call is executed completely outside of any database transaction or database lock.**
- **Phase C (Local Transaction 2):** If reduction succeeds, a conditional update query (`finalizeOrder`) commits the order state from `PENDING` to `PLACED` and clears the lease owner. If the lease expired during an extreme delay, compensation is triggered automatically.
*Source Evidence:* `order-service/service/OrderService.java` lines 89–189.

### Q11. What happens if a network timeout (HTTP 504) occurs during the inventory reduction call?
**Answer:**  
In distributed systems, a network timeout does **not** mean failure; it means the outcome is **UNKNOWN** (the packet may have reached Inventory Service and reduced stock, or it timed out before arriving).
- `OrderService.java` (lines 138–142) catches the 504 timeout and explicitly **does NOT mark the order FAILED**.
- The order remains in **`PENDING`** status.
- The background recovery scheduler (`reconcileStalePendingOrders`) waits until the 60-second placement lease expires, claims a recovery lease, and issues a safe compensation call using the stable `compensationKey` and original `reductionKey`.
*Source Evidence:* `order-service/service/OrderService.java` lines 138–142 and lines 252–309.

### Q12. How does `InventoryService` ensure atomic stock deduction without race conditions?
**Answer:**  
In `InventoryRepository.java`, we use an atomic database-level conditional update query:
```sql
UPDATE inventory 
SET quantity = quantity - :quantity 
WHERE product_id = :productId 
  AND warehouse_id = :warehouseId 
  AND quantity >= :quantity
```
- The database engine executes this row update atomically using its internal write lock.
- If `quantity >= :quantity` is true, the row is updated and returns `1`.
- If insufficient stock exists, `0` rows are updated. The application detects `updated == 0` and immediately throws `InsufficientStockException` (409 Conflict).
- No multithreaded race conditions can oversell stock.
*Source Evidence:* `inventory-service/repository/InventoryRepository.java`, `InventoryService.java` lines 151–171.

### Q13. How is idempotency enforced in `InventoryService`?
**Answer:**  
Every reduction request requires an `idempotencyKey`:
1. `inventory_idempotency_log` table enforces a database-level **UNIQUE constraint** on `idempotency_key`.
2. Inside `reduceStock()`, an idempotency record is persisted and flushed before stock is updated.
3. If a duplicate request arrives concurrently, PostgreSQL raises a `DataIntegrityViolationException`. The service catches this exception and returns the already reduced stock level without deducting stock a second time.
*Source Evidence:* `inventory-service/service/InventoryService.java` lines 118–133 and 188–203.

---

## Category 4: Inter-Service Communication & Spring Cloud Load Balancing

### Q14. What was the `@LoadBalanced` RestClient issue discovered in the codebase, and how was it solved?
**Answer:**  
- **Problem:** When a single `@LoadBalanced RestClient.Builder` bean was created, Spring Cloud Netflix Eureka's internal `RestClientEurekaHttpClient` tried to use it to contact `http://localhost:8761/eureka/`. Because the builder was `@LoadBalanced`, Spring Cloud LoadBalancer treated `"localhost"` as a logical Eureka service ID, failed to find instances named "localhost", and crashed registration with `IllegalStateException: No instances available for localhost`.
- **Solution:** In `RestClientConfig.java` for both Inventory and Order services, we defined two separate builder beans:
  1. A `@Primary` plain `RestClient.Builder` (without `@LoadBalanced`) used by Eureka infrastructure.
  2. A qualified `@LoadBalanced` `RestClient.Builder` (`@Qualifier("loadBalancedRestClientBuilder")`) injected specifically into our business clients (`ProductClient` and `InventoryClient`).
*Source Evidence:* `inventory-service/config/RestClientConfig.java`, `order-service/config/RestClientConfig.java`.

### Q15. How do you demonstrate multi-instance load balancing during Review 2?
**Answer:**  
1. Start Instance 1 of Product Service on port 8081.
2. Start Instance 2 of Product Service on port 8085 using `--server.port=8085`.
3. In Eureka (`http://localhost:8761`), verify two instances are registered under application `PRODUCT-SERVICE`.
4. `product-service` includes `InstancePortFilter.java` which adds an HTTP response header `X-Instance-Port: <port>`.
5. Send 20 successive `GET /api/products` requests through the API Gateway (`http://localhost:8080/api/products`).
6. Inspecting the `X-Instance-Port` header in the responses reveals traffic distributed between `8081` and `8085` via Spring Cloud LoadBalancer's round-robin algorithm.
*Source Evidence:* `product-service/config/InstancePortFilter.java`.

### Q16. What is the difference between `@RestController` and `@Controller`?
**Answer:**  
- `@Controller` is the traditional Spring MVC annotation used to return server-side rendered HTML views (via Thymeleaf or JSP).
- `@RestController` is a convenience stereotype annotation combining `@Controller` and `@ResponseBody`. Every handler method automatically serializes the returned domain object directly into JSON/XML written to the HTTP response body.
*Source Evidence:* Used across `AuthController`, `ProductController`, `InventoryController`, `OrderController`.
