# OmniStock Retail (PS017) – Live Review 2 Demonstration Runbook

**Goal:** Execute a flawless, step-by-step live demonstration for Review 2 faculty examiners using Postman and PostgreSQL verification.

---

## 1. Pre-Demonstration Checklist & Environment Setup

### 1.1 Verify PostgreSQL Service
Ensure the local PostgreSQL 17 Windows service is running on port 5432:
```powershell
Get-Service postgresql*
```

### 1.2 Open PowerShell Terminals & Set Environment Variables
In each terminal session where microservices are launched, set the shared environment variables:
```powershell
$env:DB_PASSWORD = "2400032707"
$env:JWT_SECRET = "AvDzH8+dXCTL0CzV2UeFnZkpDlNsNkwfw8V6xi4U0GM="
$env:INTERNAL_GATEWAY_KEY = "int-gw-key-9f8a7b6c5d4e3f2a1b0c9d8e7f6a5b4c3d2e1"
```

### 1.3 Service Launch Sequence
Open 7 separate terminals (or use Spring Tool Suite Boot Dashboard) and start services in this exact order:

| Step | Service | Port | Command / Arguments |
|:---:|---|:---:|---|
| **1** | `discovery-server` | 8761 | `java -jar .\discovery-server\target\discovery-server-0.0.1-SNAPSHOT.jar` |
| **2** | `auth-service` | 8082 | `java -jar .\auth-service\target\auth-service-0.0.1-SNAPSHOT.jar` |
| **3** | `product-service` (Inst 1) | 8081 | `java -jar .\product-service\target\product-service-0.0.1-SNAPSHOT.jar` |
| **4** | `inventory-service` | 8083 | `java -jar .\inventory-service\target\inventory-service-0.0.1-SNAPSHOT.jar` |
| **5** | `order-service` | 8084 | `java -jar .\order-service\target\order-service-0.0.1-SNAPSHOT.jar` |
| **6** | `api-gateway` | 8080 | `java -jar .\api-gateway\target\api-gateway-0.0.1-SNAPSHOT.jar` |
| **7** | `product-service` (Inst 2) | 8085 | `java -jar .\product-service\target\product-service-0.0.1-SNAPSHOT.jar --server.port=8085` |

### 1.4 Verify Eureka Registry
Open a browser and navigate to:
```
http://localhost:8761
```
Verify that all 5 applications appear under **Instances currently registered with Eureka**:
- `API-GATEWAY` (1 instance: port 8080)
- `AUTH-SERVICE` (1 instance: port 8082)
- `PRODUCT-SERVICE` (2 instances: ports 8081, 8085)
- `INVENTORY-SERVICE` (1 instance: port 8083)
- `ORDER-SERVICE` (1 instance: port 8084)

---

## 2. Step-by-Step Live Demonstration Scenarios

Import the Postman Collection:  
`review-2-documentation/omnistock_postman_collection.json` into Postman or STS.

---

### Step 1: User Registration & Password Hashing
**Objective:** Demonstrate user registration, BCrypt password encryption, and database persistence.
- **Method:** `POST`
- **URL:** `http://localhost:8080/api/auth/register`
- **Header:** `Content-Type: application/json`
- **Body:**
  ```json
  {
    "username": "demo_shopper",
    "email": "shopper@omnistock.com",
    "password": "ShopperPassword123!",
    "role": "USER"
  }
  ```
- **Expected Status:** `201 Created`
- **Expected Response:** User JSON containing `userId: 1`, `email: "shopper@omnistock.com"`, and `password: null` (password is never exposed).
- **PostgreSQL Verification:**
  ```sql
  -- Connect to ecommerce_auth_db
  SELECT user_id, username, email, role, password FROM users WHERE email='shopper@omnistock.com';
  ```
  *Show faculty that the password column stores a BCrypt hash (`$2a$10$...`), never plain text.*

---

### Step 2: User Login & JWT Token Generation
**Objective:** Demonstrate credential validation and generation of an HS256 signed JWT.
- **Method:** `POST`
- **URL:** `http://localhost:8080/api/auth/login`
- **Body:**
  ```json
  {
    "email": "shopper@omnistock.com",
    "password": "ShopperPassword123!"
  }
  ```
- **Expected Status:** `200 OK`
- **Expected Response:**
  ```json
  {
    "token": "eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9...",
    "tokenType": "Bearer",
    "userId": 1,
    "username": "demo_shopper",
    "role": "USER"
  }
  ```
- **Faculty Demonstration Tip:** Copy the token and paste it into [jwt.io](https://jwt.io). Show the faculty the decoded Header (`"alg": "HS256"`), and the Payload claims (`sub`, `userId`, `role`, `iat`, `exp`).

---

### Step 3: Security & Token Tampering Detection
**Objective:** Prove that the Gateway blocks tampered tokens and missing tokens.

#### 3A. Missing Token (Expected: 401 Unauthorized)
- **Request:** `GET http://localhost:8080/api/products` (No Authorization header)
- **Response:** `401 Unauthorized` (`{"error": "Missing or invalid Authorization header"}`)

#### 3B. Tampered Token (Expected: 401 Unauthorized)
- **Request:** `GET http://localhost:8080/api/products`
- **Header:** `Authorization: Bearer <VALID_TOKEN_WITH_ONE_CHARACTER_ALTERED>`
- **Response:** `401 Unauthorized` (`{"error": "Invalid or expired JWT token"}`)

#### 3C. Role Spoofing Prevention (Expected: 403 Forbidden)
- **Request:** `POST http://localhost:8080/api/products`
- **Headers:**
  - `Authorization: Bearer <USER_TOKEN>`
  - `X-User-Role: ADMIN` *(Client attempts to inject admin role header)*
- **Body:** `{"name": "Hacked Product", "price": 9.99, "category": "Test"}`
- **Response:** `403 Forbidden` (`{"error": "Access denied: ADMIN role required to manage products"}`)
- *Explain: Gateway stripped the spoofed `X-User-Role` header, validated the real role from the token (`USER`), and blocked the request.*

---

### Step 4: Admin Product Catalog CRUD & Load Balancing

#### 4A. Register and Login ADMIN Account
- Register `admin@omnistock.com` and obtain `<ADMIN_TOKEN>`.

#### 4B. Create Product (ADMIN Only)
- **Method:** `POST`
- **URL:** `http://localhost:8080/api/products`
- **Header:** `Authorization: Bearer <ADMIN_TOKEN>`
- **Body:**
  ```json
  {
    "name": "Sony WH-1000XM5 Headphones",
    "description": "Premium noise cancelling wireless headphones",
    "price": 349.99,
    "category": "Electronics"
  }
  ```
- **Expected Status:** `201 Created` (`id: 1`)
- **PostgreSQL Verification:**
  ```sql
  -- Connect to ecommerce_product_db
  SELECT * FROM product WHERE id = 1;
  ```

#### 4C. Demonstrate Dual-Instance Load Balancing
- Execute `GET http://localhost:8080/api/products` repeatedly (or run a 20-request loop in PowerShell).
- Inspect the **`X-Instance-Port`** response header.
- Notice the responses alternating between:
  ```
  X-Instance-Port: 8081
  X-Instance-Port: 8085
  ```
- *Explain to faculty: Spring Cloud LoadBalancer is actively distributing traffic across both registered instances via round-robin.*

---

### Step 5: Inventory Restocking & Inter-Service Validation
**Objective:** Demonstrate that Inventory Service queries Product Service to ensure the product exists before allocating stock.
- **Method:** `POST`
- **URL:** `http://localhost:8080/api/inventory`
- **Header:** `Authorization: Bearer <ADMIN_TOKEN>`
- **Body:**
  ```json
  {
    "productId": 1,
    "warehouseId": 1,
    "quantity": 50
  }
  ```
- **Expected Status:** `201 Created`
- **PostgreSQL Verification:**
  ```sql
  -- Connect to ecommerce_inventory_db
  SELECT * FROM inventory WHERE product_id = 1 AND warehouse_id = 1;
  ```
  *Shows: `product_id: 1, warehouse_id: 1, quantity: 50`.*

---

### Step 6: Order Placement 3-Phase Saga Workflow

#### 6A. Successful Order Placement
- **Method:** `POST`
- **URL:** `http://localhost:8080/api/orders`
- **Headers:**
  - `Authorization: Bearer <USER_TOKEN>`
  - `Idempotency-Key: order-live-demo-01`
- **Body:**
  ```json
  {
    "productId": 1,
    "warehouseId": 1,
    "quantity": 2
  }
  ```
- **Expected Status:** `201 Created`
- **Expected Response:**
  ```json
  {
    "orderId": 1,
    "userId": 1,
    "productId": 1,
    "warehouseId": 1,
    "quantity": 2,
    "status": "PLACED"
  }
  ```
- **PostgreSQL Multi-Database Verification:**
  ```sql
  -- In ecommerce_order_db:
  SELECT order_id, user_id, status, idempotency_key FROM orders WHERE order_id = 1;
  -- Output: status = 'PLACED'

  -- In ecommerce_inventory_db:
  SELECT quantity FROM inventory WHERE product_id = 1 AND warehouse_id = 1;
  -- Output: quantity has been atomically reduced from 50 to 48!

  SELECT * FROM inventory_idempotency_log;
  -- Shows action_type = 'REDUCE' with unique reduction key recorded
  ```

#### 6B. Duplicate Submission Test (Idempotency Protection)
- Resend the exact same request above with `Idempotency-Key: order-live-demo-01`.
- **Expected Status:** `200 OK` (Cached order returned).
- **PostgreSQL Verification:** Check `inventory` quantity; it is still **48** (no double-deduction occurred).

#### 6C. Insufficient Stock Handling
- Send an order with `"quantity": 999`.
- **Expected Status:** `409 Conflict` (`Insufficient stock`).
- **PostgreSQL Verification:** Order in `ecommerce_order_db` is marked `FAILED`; inventory stock remains intact at 48.

---

### Step 7: Order Ownership & Privacy Enforcement
- Have User B attempt to view User A's order:
  `GET http://localhost:8080/api/orders/1` using User B's token.
- **Expected Status:** `403 Forbidden` (`{"error": "Access denied: You do not have permission to view this order"}`).
- When Admin calls `GET http://localhost:8080/api/orders`, all system orders are returned.
