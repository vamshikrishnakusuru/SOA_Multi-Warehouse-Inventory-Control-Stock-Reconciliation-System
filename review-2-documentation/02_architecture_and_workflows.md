# OmniStock Retail (PS017) – Architecture & Visual Workflows

This document contains visual diagrams and sequence workflows representing the runtime behavior, security boundaries, and distributed transactions across the OmniStock Retail system.

---

## 1. High-Level Microservices Architecture Diagram

```mermaid
flowchart TD
    Client["Client / Postman / STS"] -->|Port 8080| GW["API Gateway (Port 8080)"]

    subgraph RegistryTier ["Service Discovery Tier"]
        Eureka["Eureka Discovery Server (Port 8761)"]
    end

    GW -.->|1. Fetch Service Registry| Eureka
    AuthSvc -.->|Register Application| Eureka
    ProdSvc1 -.->|Register Instance 1| Eureka
    ProdSvc2 -.->|Register Instance 2| Eureka
    InvSvc -.->|Register Application| Eureka
    OrdSvc -.->|Register Application| Eureka

    subgraph BusinessTier ["Domain Services Tier"]
        AuthSvc["Auth Service (Port 8082)"]
        ProdSvc1["Product Service Inst 1 (Port 8081)"]
        ProdSvc2["Product Service Inst 2 (Port 8085)"]
        InvSvc["Inventory Service (Port 8083)"]
        OrdSvc["Order Service (Port 8084)"]
    end

    GW -->|/api/auth/**| AuthSvc
    GW -->|"/api/products/** (Round Robin)"| ProdSvc1
    GW -->|"/api/products/** (Round Robin)"| ProdSvc2
    GW -->|/api/inventory/**| InvSvc
    GW -->|/api/orders/**| OrdSvc

    InvSvc -->|"REST (lb://product-service)"| ProdSvc1
    OrdSvc -->|"REST (lb://inventory-service)"| InvSvc

    subgraph DataTier ["PostgreSQL Database Tier (Port 5432)"]
        DB1[("ecommerce_auth_db")]
        DB2[("ecommerce_product_db")]
        DB3[("ecommerce_inventory_db")]
        DB4[("ecommerce_order_db")]
    end

    AuthSvc --> DB1
    ProdSvc1 --> DB2
    ProdSvc2 --> DB2
    InvSvc --> DB3
    OrdSvc --> DB4
```

---

## 2. Eureka Service Registration and Resolution Flow

```mermaid
sequenceDiagram
    autonumber
    participant Svc as Microservice (e.g. Order Service)
    participant Eureka as Eureka Server (8761)
    participant GW as API Gateway (8080)
    participant Target as Target Service (Inventory Service 8083)

    Note over Svc,Eureka: 1. Registration Phase on Startup
    Svc->>Eureka: POST /eureka/apps/ORDER-SERVICE (Host, IP: 192.168.1.x, Port: 8084)
    Eureka-->>Svc: 204 No Content (Registered)
    
    loop Every 30 Seconds
        Svc->>Eureka: PUT /eureka/apps/ORDER-SERVICE/... (Heartbeat renew)
        Eureka-->>Svc: 200 OK
    end

    Note over GW,Target: 2. Request Routing Phase
    GW->>Eureka: GET /eureka/apps (Periodic cache refresh)
    Eureka-->>GW: Full registry JSON
    GW->>Target: Forward request to resolved IP:Port (192.168.1.x:8083)
```

---

## 3. JWT Authentication and Header Injection Security Flow

```mermaid
sequenceDiagram
    autonumber
    actor User as Client
    participant GW as API Gateway (8080)
    participant Auth as Auth Service (8082)
    participant DB as Auth PostgreSQL

    Note over User,Auth: Phase 1: User Login & Token Generation
    User->>GW: POST /api/auth/login (email, password)
    GW->>Auth: Forward to Auth Service
    Auth->>DB: SELECT * FROM users WHERE email = ?
    Auth->>Auth: BCrypt.checkpw(password, user.password)
    Auth->>Auth: JwtService.generateToken(userId, username, role)
    Auth-->>User: 200 OK (JWT Token with HS256 signature)

    Note over User,GW: Phase 2: Subsequent Authenticated Requests
    User->>GW: GET /api/orders (Authorization: Bearer <JWT>)
    GW->>GW: 1. Strip client-supplied X-User-Id, X-User-Role, X-Gateway-Key
    GW->>GW: 2. Validate token signature with HMAC-SHA256
    GW->>GW: 3. Verify token has not expired
    GW->>GW: 4. Extract claims (userId=5, role="USER")
    GW->>GW: 5. Inject verified X-User-Id, X-User-Role, X-Gateway-Key headers
    GW->>GW: 6. Route to downstream microservice
```

---

## 4. API Gateway Perimeter Security & Header Sanitization Flow

```mermaid
flowchart TD
    Req["Incoming HTTP Request"] --> CheckSec{"RouteValidator: Is Path Secured?"}

    CheckSec -- No (Register, Login, Health) --> InjectKeyOnly["Inject X-Gateway-Key only"]
    InjectKeyOnly --> ForwardPub["Forward to Downstream Service"]

    CheckSec -- Yes --> CheckAuth{"Authorization Header Present and starts with 'Bearer '?"}
    CheckAuth -- No --> Err401["Return 401 Unauthorized (Missing Header)"]

    CheckAuth -- Yes --> VerifySig{"JJWT Verify Signature and Expiration (HS256)"}
    VerifySig -- Invalid / Expired / Tampered --> Err401Sig["Return 401 Unauthorized (Invalid Token)"]

    VerifySig -- Valid --> ExtractClaims["Extract userId, username, role"]
    ExtractClaims --> StripSpoof["Strip any client-supplied X-User-*, X-Gateway-Key"]
    
    StripSpoof --> CheckRole{"Path requires ADMIN and role != ADMIN?"}
    CheckRole -- Yes (Non-ADMIN modifying products/inventory) --> Err403["Return 403 Forbidden (ADMIN required)"]

    CheckRole -- No --> InjectClaims["Inject Verified X-User-Id, X-User-Role, X-Gateway-Key"]
    InjectClaims --> RouteDownstream["Spring Cloud LoadBalancer: Forward via lb://<service-id>"]

    RouteDownstream --> DownstreamFilter{"Downstream GatewaySecurityFilter: X-Gateway-Key matches?"}
    DownstreamFilter -- No (Direct bypass attempt) --> ErrDirect401["Return 401 Unauthorized (Direct Access Forbidden)"]
    DownstreamFilter -- Yes --> ControllerExec["Execute Business Controller & Service"]
```

---

## 5. Order Placement 3-Phase Saga Workflow

```mermaid
sequenceDiagram
    autonumber
    actor Customer as User Client
    participant GW as API Gateway (8080)
    participant OS as Order Service (8084)
    participant ODB as Order DB
    participant IS as Inventory Service (8083)
    participant IDB as Inventory DB

    Customer->>GW: POST /api/orders (Idempotency-Key: "order-123", productId: 101, qty: 2)
    GW->>OS: Forward with X-User-Id: 5, Idempotency-Key
    
    rect rgb(235, 245, 255)
    Note over OS,ODB: Phase A: Local Transaction 1 (Pre-persist Intent)
    OS->>OS: Fast-path lookup for duplicate idempotency key
    OS->>ODB: INSERT orders (userId=5, prod=101, qty=2, status='PENDING', leaseExpiresAt=now()+60s, reductionKey, compKey)
    ODB-->>OS: Committed (orderId=42, status=PENDING)
    end

    rect rgb(255, 245, 235)
    Note over OS,IS: Phase B: Remote Inventory Reduction (Outside Local DB Transaction)
    OS->>IS: POST /api/inventory/reduce (productId=101, warehouseId=1, quantity=2, reductionKey)
    IS->>IDB: INSERT idempotency_log (key=reductionKey, action='REDUCE')
    IS->>IDB: UPDATE inventory SET quantity = quantity - 2 WHERE quantity >= 2
    IDB-->>IS: 1 row updated
    IS-->>OS: 200 OK (success=true, remaining=48)
    end

    rect rgb(235, 255, 235)
    Note over OS,ODB: Phase C: Local Transaction 2 (Finalize Order)
    OS->>ODB: UPDATE orders SET status='PLACED', leaseOwner=null WHERE orderId=42 AND leaseOwner=placementToken
    ODB-->>OS: 1 row updated
    end

    OS-->>GW: 201 Created (OrderResponse: orderId=42, status=PLACED)
    GW-->>Customer: 201 Created
```

---

## 6. Distributed Order State Machine & Recovery Workflow

```mermaid
stateDiagram-v2
    [*] --> PENDING: Phase A (Local TX 1: Intent Pre-persisted with 60s lease)

    PENDING --> PLACED: Phase B (Remote reduction OK) and Phase C (Local TX 2 commits)
    PENDING --> FAILED: Phase B Definite Failure (409 Insufficient Stock / 404 Product Not Found)
    
    PENDING --> PENDING: Phase B Timeout 504 (Outcome UNKNOWN: order left PENDING)
    
    PENDING --> CANCELLED: Background Recovery Scheduler (Lease expired, compensation confirmed)

    PLACED --> [*]: Terminal Success State
    FAILED --> [*]: Terminal Failure State
    CANCELLED --> [*]: Terminal Reconciled State
```
