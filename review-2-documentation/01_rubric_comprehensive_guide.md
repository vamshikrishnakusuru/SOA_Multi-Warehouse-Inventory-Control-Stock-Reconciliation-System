# OmniStock Retail (PS017) – Official Review 2 Comprehensive Rubric Guide

**Project Title:** Multi-Warehouse Inventory Control & Stock Reconciliation System  
**Component Modules:** `discovery-server`, `api-gateway`, `auth-service`, `product-service`, `inventory-service`, `order-service`  
**Technology Stack:** Java 17, Spring Boot 4.0.8/4.1.x, Spring Cloud 2025.1.3, Spring Security 6, Spring Data JPA, PostgreSQL 17, Netflix Eureka, JJWT 0.12.6, Maven  

---

## Rubric 1: Microservice Implementation, Service Discovery and Configuration

### 1.1 Microservices Architecture and Separation of Concerns
OmniStock Retail implements a decoupled, domain-driven microservices architecture:
- **Database-per-Service:** Each business microservice connects exclusively to its own independent PostgreSQL database schema on port 5432:
  - `ecommerce_auth_db` for `auth-service`
  - `ecommerce_product_db` for `product-service`
  - `ecommerce_inventory_db` for `inventory-service`
  - `ecommerce_order_db` for `order-service`
  Zero cross-database foreign keys, joins, or shared tables exist.
- **Single Responsibility Domain Boundary:**
  - `auth-service` manages credentials, password hashing, and token issuance. It has no knowledge of products or stock.
  - `product-service` manages product metadata (name, description, price, category). It does not track quantities in stock.
  - `inventory-service` tracks physical warehouse locations and stock counts for product IDs. It validates product existence via REST calls to `product-service`.
  - `order-service` handles customer orders, orchestrates the 3-Phase Saga, and manages placement leases and compensation.

### 1.2 Individual Spring Boot Application Structure & File Breakdown

#### 1. Discovery Server (`discovery-server`, Port 8761)
- **Main Class:** [DiscoveryServerApplication.java](file:///c:/Users/hi/Desktop/Ecommerce-microservices/discovery-server/src/main/java/com/ecommerce/discoveryserver/DiscoveryServerApplication.java) annotated with `@SpringBootApplication` and `@EnableEurekaServer`.
- **Configuration:** [application.properties](file:///c:/Users/hi/Desktop/Ecommerce-microservices/discovery-server/src/main/resources/application.properties) sets `server.port=8761`, `eureka.client.register-with-eureka=false`, `eureka.client.fetch-registry=false`. Development profile `application-dev.properties` disables self-preservation (`eureka.server.enable-self-preservation=false`) to prevent zombie instances during local tests.
- **Actuator:** Configured with `management.endpoints.web.exposure.include=health,info` and `management.endpoint.health.show-details=never`.

#### 2. API Gateway (`api-gateway`, Port 8080)
- **Main Class:** [ApiGatewayApplication.java](file:///c:/Users/hi/Desktop/Ecommerce-microservices/api-gateway/src/main/java/com/ecommerce/apigateway/ApiGatewayApplication.java) annotated with `@SpringBootApplication` and `@EnableDiscoveryClient`.
- **Filters & Utilities:**
  - [AuthenticationFilter.java](file:///c:/Users/hi/Desktop/Ecommerce-microservices/api-gateway/src/main/java/com/ecommerce/apigateway/filter/AuthenticationFilter.java): GlobalFilter with order `-1` (runs before routing). Strips client-supplied identity headers, validates JWT signature and claims via `JwtUtil`, enforces ADMIN-only permissions on mutating endpoints, and injects downstream headers.
  - [RouteValidator.java](file:///c:/Users/hi/Desktop/Ecommerce-microservices/api-gateway/src/main/java/com/ecommerce/apigateway/filter/RouteValidator.java): Determines if an incoming HTTP request is unsecured (e.g. `POST /api/auth/register`, `POST /api/auth/login`, `GET /actuator/health`).
  - [JwtUtil.java](file:///c:/Users/hi/Desktop/Ecommerce-microservices/api-gateway/src/main/java/com/ecommerce/apigateway/config/JwtUtil.java): Validates token signature and extracts `userId`, `username`, and `role`.
- **Configuration:** [application.yml](file:///c:/Users/hi/Desktop/Ecommerce-microservices/api-gateway/src/main/resources/application.yml) maps routes using the Spring Cloud LoadBalancer `lb://` URI scheme.

#### 3. Authentication Service (`auth-service`, Port 8082)
- **Main Class:** [AuthServiceApplication.java](file:///c:/Users/hi/Desktop/Ecommerce-microservices/auth-service/src/main/java/com/ecommerce/authservice/AuthServiceApplication.java) (`@SpringBootApplication`, `@EnableDiscoveryClient`).
- **Controller:** [AuthController.java](file:///c:/Users/hi/Desktop/Ecommerce-microservices/auth-service/src/main/java/com/ecommerce/authservice/controller/AuthController.java): Exposes `POST /api/auth/register` and `POST /api/auth/login`. Sets password to `null` before returning `User` entity to client.
- **Service:** [AuthService.java](file:///c:/Users/hi/Desktop/Ecommerce-microservices/auth-service/src/main/java/com/ecommerce/authservice/service/AuthService.java): Encodes password with BCrypt, saves user in repository, checks credentials on login, and delegates token creation to `JwtService`.
- **Security:**
  - [SecurityConfig.java](file:///c:/Users/hi/Desktop/Ecommerce-microservices/auth-service/src/main/java/com/ecommerce/authservice/config/SecurityConfig.java): Configures `BCryptPasswordEncoder`, stateless session (`SessionCreationPolicy.STATELESS`), disables CSRF, permits `/api/auth/**` and `/actuator/**`, and protects any other endpoint.
  - [JwtService.java](file:///c:/Users/hi/Desktop/Ecommerce-microservices/auth-service/src/main/java/com/ecommerce/authservice/security/JwtService.java): Generates and parses tokens using HMAC-SHA256 (`HS256`) with a 1-hour expiration.
  - [JwtAuthenticationFilter.java](file:///c:/Users/hi/Desktop/Ecommerce-microservices/auth-service/src/main/java/com/ecommerce/authservice/security/JwtAuthenticationFilter.java): Internal request filter parsing Bearer tokens into `SecurityContextHolder`.
- **Entity & Repository:** [User.java](file:///c:/Users/hi/Desktop/Ecommerce-microservices/auth-service/src/main/java/com/ecommerce/authservice/entity/User.java) (`users` table: `userId`, `username`, `email`, `password`, `role`), [UserRepository.java](file:///c:/Users/hi/Desktop/Ecommerce-microservices/auth-service/src/main/java/com/ecommerce/authservice/repository/UserRepository.java).
- **DTOs:** [LoginRequest.java](file:///c:/Users/hi/Desktop/Ecommerce-microservices/auth-service/src/main/java/com/ecommerce/authservice/dto/LoginRequest.java), [LoginResponse.java](file:///c:/Users/hi/Desktop/Ecommerce-microservices/auth-service/src/main/java/com/ecommerce/authservice/dto/LoginResponse.java).

#### 4. Product Service (`product-service`, Port 8081 / 8085)
- **Main Class:** [ProductServiceApplication.java](file:///c:/Users/hi/Desktop/Ecommerce-microservices/product-service/src/main/java/com/ecommerce/productservice/ProductServiceApplication.java) (`@SpringBootApplication`, `@EnableDiscoveryClient`).
- **Controller:** [ProductController.java](file:///c:/Users/hi/Desktop/Ecommerce-microservices/product-service/src/main/java/com/ecommerce/productservice/controller/ProductController.java): REST endpoints for `POST /api/products`, `GET /api/products`, `GET /api/products/{id}`, `PUT /api/products/{id}`, `DELETE /api/products/{id}`.
- **Service & Repository:** [ProductService.java](file:///c:/Users/hi/Desktop/Ecommerce-microservices/product-service/src/main/java/com/ecommerce/productservice/service/ProductService.java), [ProductRepository.java](file:///c:/Users/hi/Desktop/Ecommerce-microservices/product-service/src/main/java/com/ecommerce/productservice/repository/ProductRepository.java).
- **Entity:** [Product.java](file:///c:/Users/hi/Desktop/Ecommerce-microservices/product-service/src/main/java/com/ecommerce/productservice/entity/Product.java) (`product` table: `id`, `name`, `description`, `price`, `category`).
- **Security & Instance Tracking:**
  - [GatewaySecurityFilter.java](file:///c:/Users/hi/Desktop/Ecommerce-microservices/product-service/src/main/java/com/ecommerce/productservice/config/GatewaySecurityFilter.java): Rejects requests lacking valid `X-Gateway-Key` with 401 Unauthorized; verifies `X-User-Role: ADMIN` for mutating requests.
  - [InstancePortFilter.java](file:///c:/Users/hi/Desktop/Ecommerce-microservices/product-service/src/main/java/com/ecommerce/productservice/config/InstancePortFilter.java): Injects `X-Instance-Port` header into every response to demonstrate load balancing across port 8081 and 8085.

#### 5. Inventory Service (`inventory-service`, Port 8083)
- **Main Class:** [InventoryServiceApplication.java](file:///c:/Users/hi/Desktop/Ecommerce-microservices/inventory-service/src/main/java/com/ecommerce/inventoryservice/InventoryServiceApplication.java) (`@SpringBootApplication`, `@EnableDiscoveryClient`).
- **Controller:** [InventoryController.java](file:///c:/Users/hi/Desktop/Ecommerce-microservices/inventory-service/src/main/java/com/ecommerce/inventoryservice/controller/InventoryController.java): Endpoints:
  - `POST /api/inventory`: Add or restock inventory (ADMIN only).
  - `GET /api/inventory/product/{productId}`: View stock across warehouses.
  - `POST /api/inventory/check`: Verify stock availability.
  - `POST /api/inventory/reduce`: Atomic stock reduction with idempotency key.
  - `POST /api/inventory/compensate`: Saga compensation restoring deducted stock.
- **Service:** [InventoryService.java](file:///c:/Users/hi/Desktop/Ecommerce-microservices/inventory-service/src/main/java/com/ecommerce/inventoryservice/service/InventoryService.java): Coordinates calls to `ProductClient` to ensure product exists before stocking; executes atomic database updates (`reduceStockAtomically`, `restoreStockAtomically`); enforces idempotency via `inventory_idempotency_log`.
- **Entities & Repositories:**
  - [Inventory.java](file:///c:/Users/hi/Desktop/Ecommerce-microservices/inventory-service/src/main/java/com/ecommerce/inventoryservice/entity/Inventory.java) (`inventory` table: `id`, `productId`, `warehouseId`, `quantity`, unique constraint on `(productId, warehouseId)`).
  - [InventoryIdempotencyLog.java](file:///c:/Users/hi/Desktop/Ecommerce-microservices/inventory-service/src/main/java/com/ecommerce/inventoryservice/entity/InventoryIdempotencyLog.java) (`inventory_idempotency_log` table: `id`, `idempotencyKey` UNIQUE, `actionType`, `originalReductionKey`, `productId`, `warehouseId`, `quantity`, `createdAt`).
  - [InventoryRepository.java](file:///c:/Users/hi/Desktop/Ecommerce-microservices/inventory-service/src/main/java/com/ecommerce/inventoryservice/repository/InventoryRepository.java), [InventoryIdempotencyLogRepository.java](file:///c:/Users/hi/Desktop/Ecommerce-microservices/inventory-service/src/main/java/com/ecommerce/inventoryservice/repository/InventoryIdempotencyLogRepository.java).
- **Inter-Service REST Configuration:**
  - [RestClientConfig.java](file:///c:/Users/hi/Desktop/Ecommerce-microservices/inventory-service/src/main/java/com/ecommerce/inventoryservice/config/RestClientConfig.java): Provides `@Primary` plain `RestClient.Builder` and `@LoadBalanced` qualified builder.
  - [ProductClient.java](file:///c:/Users/hi/Desktop/Ecommerce-microservices/inventory-service/src/main/java/com/ecommerce/inventoryservice/client/ProductClient.java): Injects `X-Gateway-Key` and queries `http://product-service/api/products/{id}`.

#### 6. Order Service (`order-service`, Port 8084)
- **Main Class:** [OrderServiceApplication.java](file:///c:/Users/hi/Desktop/Ecommerce-microservices/order-service/src/main/java/com/ecommerce/orderservice/OrderServiceApplication.java) (`@SpringBootApplication`, `@EnableDiscoveryClient`, `@EnableScheduling`).
- **Controller:** [OrderController.java](file:///c:/Users/hi/Desktop/Ecommerce-microservices/order-service/src/main/java/com/ecommerce/orderservice/controller/OrderController.java): Endpoints:
  - `POST /api/orders`: Place order (requires `Idempotency-Key` header and valid user identity).
  - `GET /api/orders`: Get orders (returns authenticated user's own orders, or all orders if role is ADMIN).
  - `GET /api/orders/{orderId}`: Get order by ID with ownership enforcement.
- **Service:** [OrderService.java](file:///c:/Users/hi/Desktop/Ecommerce-microservices/order-service/src/main/java/com/ecommerce/orderservice/service/OrderService.java):
  - 3-Phase Saga workflow: Phase A (local pre-persist intent with 60s lease), Phase B (remote stock reduction via `InventoryClient`), Phase C (local order finalization to `PLACED`).
  - Background recovery scheduler (`@Scheduled(fixedDelay = 60000)`): Scans for expired PENDING leases and executes compensation with `compensationKey`.
- **Entity & Repository:**
  - [Order.java](file:///c:/Users/hi/Desktop/Ecommerce-microservices/order-service/src/main/java/com/ecommerce/orderservice/entity/Order.java) (`orders` table: `orderId`, `userId`, `productId`, `warehouseId`, `quantity`, `status`, `idempotencyKey` UNIQUE, `reductionKey`, `compensationKey`, `leaseOwner`, `leaseExpiresAt`, `createdAt`, `updatedAt`).
  - [OrderStatus.java](file:///c:/Users/hi/Desktop/Ecommerce-microservices/order-service/src/main/java/com/ecommerce/orderservice/entity/OrderStatus.java): `PENDING`, `PLACED`, `FAILED`, `CANCELLED`.
  - [OrderRepository.java](file:///c:/Users/hi/Desktop/Ecommerce-microservices/order-service/src/main/java/com/ecommerce/orderservice/repository/OrderRepository.java): Includes atomic conditional update queries (`finalizeOrder`, `claimLease`, `findStaleOrders`).
- **Inter-Service REST Configuration:**
  - [RestClientConfig.java](file:///c:/Users/hi/Desktop/Ecommerce-microservices/order-service/src/main/java/com/ecommerce/orderservice/config/RestClientConfig.java): Connect timeout 2000 ms, read timeout 5000 ms.
  - [InventoryClient.java](file:///c:/Users/hi/Desktop/Ecommerce-microservices/order-service/src/main/java/com/ecommerce/orderservice/client/InventoryClient.java): Calls `http://inventory-service/api/inventory/reduce` and `http://inventory-service/api/inventory/compensate` with `X-Gateway-Key`.

### 1.3 Service Discovery Architecture: Eureka Server and Clients
- **Eureka Server:** Runs at `http://localhost:8761/eureka/`. Acts as the service phonebook where every service instance registers its hostname, IP, port, and health status.
- **Instance Registration:**
  ```properties
  eureka.client.service-url.defaultZone=http://localhost:8761/eureka/
  eureka.client.register-with-eureka=true
  eureka.client.fetch-registry=true
  ```
  Eureka clients send periodic heartbeats (default every 30 seconds). If Eureka does not receive heartbeats for 90 seconds, the instance is evicted.
- **Dynamic Resolution Without Hardcoded IPs:**
  When `InventoryClient` sends a request to `http://inventory-service/api/inventory/reduce`, Spring Cloud LoadBalancer intercepts the hostname `inventory-service`, queries the local Eureka registry cache, resolves it to `192.168.1.x:8083`, and executes the HTTP call.

### 1.4 Startup Sequence and Dependency Flow
1. **Database:** PostgreSQL 17 Windows Service running on localhost:5432.
2. **Step 1 – `discovery-server` (Port 8761):** Must be started first and ready to accept registrations.
3. **Step 2 – `auth-service` (Port 8082):** Starts and registers with Eureka.
4. **Step 3 – `product-service` Instance 1 (Port 8081):** Starts and registers with Eureka.
5. **Step 4 – `inventory-service` (Port 8083):** Starts and registers with Eureka; verifies it can reach Product Service.
6. **Step 5 – `order-service` (Port 8084):** Starts and registers with Eureka; verifies it can reach Inventory Service.
7. **Step 6 – `api-gateway` (Port 8080):** Starts and fetches registry of all downstream services.
8. **Step 7 – `product-service` Instance 2 (Port 8085):** Started with `--server.port=8085` to demonstrate multi-instance load balancing.

---

## Rubric 2: JWT Authentication and Security

### 2.1 Authentication vs. Authorization
- **Authentication:** Verifying *who the user is* (identity). Implemented in `auth-service` by verifying username and BCrypt password hash. If valid, identity claims are signed into a JWT.
- **Authorization:** Verifying *what the user is permitted to do* (access control). Implemented in `api-gateway` and downstream filters:
  - A user with role `USER` can view products (`GET /api/products`) and place orders (`POST /api/orders`).
  - Only a user with role `ADMIN` can create/update/delete products or restock inventory (`POST /api/inventory`).

### 2.2 Exact JWT Implementation Specifications
- **Signing Algorithm:** **`HS256` (HMAC with SHA-256)**:
  `Keys.hmacShaKeyFor(secretKeyString.getBytes(StandardCharsets.UTF_8))` in [JwtService.java](file:///c:/Users/hi/Desktop/Ecommerce-microservices/auth-service/src/main/java/com/ecommerce/authservice/security/JwtService.java#L23) and [JwtUtil.java](file:///c:/Users/hi/Desktop/Ecommerce-microservices/api-gateway/src/main/java/com/ecommerce/apigateway/config/JwtUtil.java#L20).
- **Structure of Generated JWT:**
  1. **Header:** `{"alg": "HS256", "typ": "JWT"}` (Base64Url encoded).
  2. **Payload:** Contains identity claims:
     - `sub`: Username (String)
     - `userId`: Numeric DB identifier (Long)
     - `role`: Role (`USER` or `ADMIN`)
     - `iat`: Epoch timestamp when token was created
     - `exp`: Epoch timestamp when token expires ($1\text{ hour} = 3{,}600{,}000\text{ ms}$)
  3. **Signature:** $\text{HMAC-SHA256}(\text{Base64Url}(Header) + "." + \text{Base64Url}(Payload), \text{SecretKey})$.
- **Signature Validation & Tampering Detection:**
  In `JwtUtil.java`:
  ```java
  public boolean isTokenValid(String token) {
      try {
          extractAllClaims(token);
          return true;
      } catch (Exception e) {
          return false;
      }
  }
  ```
  If a single bit in the header, payload, or signature is modified, JJWT throws `SignatureException` or `MalformedJwtException`, and Gateway immediately aborts with `401 Unauthorized` without forwarding to downstream services.

### 2.3 Defense-in-Depth Perimeter Security
Direct network access to backend microservices (e.g., someone attempting to call `http://localhost:8081/api/products` directly) is prevented:
1. `api-gateway` strips any client-supplied `X-Gateway-Key` header.
2. After successful JWT verification, Gateway injects the secret `X-Gateway-Key` (`${INTERNAL_GATEWAY_KEY}`).
3. Every business service runs a `GatewaySecurityFilter`:
   ```java
   String incomingKey = request.getHeader("X-Gateway-Key");
   if (incomingKey != null && incomingKey.equals(expectedGatewayKey)) {
       filterChain.doFilter(request, response);
       return;
   }
   response.setStatus(HttpStatus.UNAUTHORIZED.value());
   ```
   Direct calls without passing through the Gateway fail with `401 Unauthorized`.

---

## Rubric 3: API Gateway and Service Integration

### 3.1 Gateway Routing and Path Matching
The Gateway routes client requests based on path predicates defined in [application.yml](file:///c:/Users/hi/Desktop/Ecommerce-microservices/api-gateway/src/main/resources/application.yml):
- `/api/auth/**` $\rightarrow$ routed to `AUTH-SERVICE`
- `/api/products/**` $\rightarrow$ routed to `PRODUCT-SERVICE`
- `/api/inventory/**` $\rightarrow$ routed to `INVENTORY-SERVICE`
- `/api/orders/**` $\rightarrow$ routed to `ORDER-SERVICE`

### 3.2 Header Sanitization & Identity Propagation
In [AuthenticationFilter.java](file:///c:/Users/hi/Desktop/Ecommerce-microservices/api-gateway/src/main/java/com/ecommerce/apigateway/filter/AuthenticationFilter.java#L53-L58):
```java
ServerHttpRequest.Builder requestBuilder = request.mutate()
        .headers(headers -> {
            headers.remove("X-User-Id");
            headers.remove("X-User-Name");
            headers.remove("X-User-Role");
            headers.remove("X-Gateway-Key");
        });
```
This guarantees that an attacker cannot pass headers like `X-User-Role: ADMIN` to bypass authorization. After cryptographic validation of the JWT token, the Gateway injects the real claims extracted from the token:
- `X-User-Id`: Extracted from token claim
- `X-User-Name`: Extracted from token `sub`
- `X-User-Role`: Extracted from token claim
- `X-Gateway-Key`: Injected trusted gateway secret

### 3.3 Inter-Service Integration Scenarios
1. **Inventory $\rightarrow$ Product (`ProductClient`):** Before adding or updating stock for a product, `InventoryService` calls `productClient.getProductById(productId)`. If `product-service` returns 404, `InventoryService` throws `ProductNotFoundException`, preventing ghost inventory records.
2. **Order $\rightarrow$ Inventory (`InventoryClient`):** During order placement, `OrderService` issues an authoritative conditional deduction request `POST /api/inventory/reduce`. If stock is insufficient, `InventoryService` returns 409 Conflict.
3. **Timeout Uncertainty Handling:** If a network timeout occurs during inventory reduction, `InventoryClient` catches `ResourceAccessException` and throws `OrderProcessingException("...timed out", 504)`. `OrderService` treats the outcome as **`UNKNOWN`** and leaves the order in **`PENDING`** status rather than marking it failed prematurely. The background recovery scheduler safely reconciles the lease.

---

## Rubric 4: Testing, Validation and Demonstration

### 4.1 Automated Test Suites Audit (80 Total Tests)
All 80 tests pass across the six Maven projects:
- **`discovery-server`:** 1 test verifying Spring context loading.
- **`api-gateway`:** 18 tests verifying JWT validation, expired tokens, tampered tokens, missing tokens, unsupported roles, and role-based route blocking.
- **`auth-service`:** 5 tests verifying user registration, duplicate email handling, login success, invalid credentials, and password encoding.
- **`product-service`:** 11 tests verifying full CRUD operations, missing product handling, and gateway security key filtering.
- **`inventory-service`:** 17 tests verifying stock restock, availability check, conditional deduction, duplicate reduction idempotency, and concurrent multithreaded reductions.
- **`order-service`:** 28 tests verifying 3-Phase Saga, placement lease acquisition, timeout unknown handling, compensation key idempotency, and background recovery.

### 4.2 Live Integration Demonstration Plan
For live presentation, use the [omnistock_postman_collection.json](file:///C:/Users/hi/.gemini/antigravity/brain/ebd79a3a-8f62-46ca-8001-a03d1522f10f/omnistock_postman_collection.json) to execute requests through `http://localhost:8080`.

---

## Rubric 5: Implementation of Tasks Assigned in Review 1

### 5.1 Reconstructed Review 1 Baseline & Implementation Status

| Feature / Task | Implementation Evidence | Test Status | Live Verification Status |
|---|---|:---:|:---:|
| **1. Multi-Service Skeleton & DBs** | 6 Maven projects, 4 distinct PostgreSQL databases configured. | Tested (Context loads) | Verified on port 5432 |
| **2. Eureka Service Registration** | `@EnableEurekaServer` and `@EnableDiscoveryClient` across services. | Tested | Verified on port 8761 |
| **3. API Gateway Routing** | `application.yml` routes with `lb://` URI scheme. | Tested (Filter mocks) | Requires route casing alignment |
| **4. JWT Stateless Auth** | `BCryptPasswordEncoder`, `HS256`, 1-hour expiration. | Tested (5 unit tests) | Fully verifiable in Postman |
| **5. Product Catalog CRUD** | REST endpoints with repository persistence. | Tested (11 tests) | Fully verifiable in Postman |
| **6. Multi-Warehouse Stock** | Conditional atomic reduction query and idempotency log. | Tested (17 tests) | Fully verifiable in Postman |
| **7. Order Placement Saga** | 3-Phase Saga, placement lease, timeout UNKNOWN handling. | Tested (28 tests) | Fully verifiable in Postman |
| **8. Dual-Instance Load Balancing** | `InstancePortFilter` stamping `X-Instance-Port`. | Tested | Verifiable with 2 instances (8081 & 8085) |
