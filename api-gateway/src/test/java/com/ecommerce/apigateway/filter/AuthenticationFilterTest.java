package com.ecommerce.apigateway.filter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.web.server.ServerWebExchange;

import com.ecommerce.apigateway.config.JwtUtil;

import reactor.core.publisher.Mono;

@ExtendWith(MockitoExtension.class)
class AuthenticationFilterTest {

    private final RouteValidator routeValidator = new RouteValidator();

    @Mock
    private JwtUtil jwtUtil;

    @Mock
    private GatewayFilterChain filterChain;

    private AuthenticationFilter authenticationFilter;
    private final String trustedGatewayKey = "test-gateway-secret-key-123";

    @BeforeEach
    void setUp() {
        authenticationFilter = new AuthenticationFilter(routeValidator, jwtUtil, trustedGatewayKey);
    }

    // 1. Tampered / invalid token signature returns 401
    @Test
    void testTamperedToken_Returns401() {
        MockServerHttpRequest request = MockServerHttpRequest
                .get("/api/products")
                .header(HttpHeaders.AUTHORIZATION, "Bearer tampered-token")
                .build();
        MockServerWebExchange exchange = MockServerWebExchange.from(request);

        when(jwtUtil.isTokenValid("tampered-token")).thenReturn(false);

        Mono<Void> result = authenticationFilter.filter(exchange, filterChain);
        result.block();

        assertEquals(HttpStatus.UNAUTHORIZED, exchange.getResponse().getStatusCode());
        verify(filterChain, never()).filter(any());
    }

    // 2. Missing Authorization header returns 401
    @Test
    void testMissingAuthorizationHeader_Returns401() {
        MockServerHttpRequest request = MockServerHttpRequest
                .get("/api/products")
                .build();
        MockServerWebExchange exchange = MockServerWebExchange.from(request);

        Mono<Void> result = authenticationFilter.filter(exchange, filterChain);
        result.block();

        assertEquals(HttpStatus.UNAUTHORIZED, exchange.getResponse().getStatusCode());
        verify(filterChain, never()).filter(any());
    }

    // 3. Malformed Authorization header (no Bearer prefix) returns 401
    @Test
    void testMalformedAuthorizationHeader_NoBearer_Returns401() {
        MockServerHttpRequest request = MockServerHttpRequest
                .get("/api/products")
                .header(HttpHeaders.AUTHORIZATION, "Basic dXNlcjpwYXNz")
                .build();
        MockServerWebExchange exchange = MockServerWebExchange.from(request);

        Mono<Void> result = authenticationFilter.filter(exchange, filterChain);
        result.block();

        assertEquals(HttpStatus.UNAUTHORIZED, exchange.getResponse().getStatusCode());
        verify(filterChain, never()).filter(any());
    }

    // 4. Missing userId claim returns 401
    @Test
    void testMissingUserIdClaim_Returns401() {
        MockServerHttpRequest request = MockServerHttpRequest
                .get("/api/products")
                .header(HttpHeaders.AUTHORIZATION, "Bearer token-no-userid")
                .build();
        MockServerWebExchange exchange = MockServerWebExchange.from(request);

        when(jwtUtil.isTokenValid("token-no-userid")).thenReturn(true);
        when(jwtUtil.extractUsername("token-no-userid")).thenReturn("john");
        when(jwtUtil.extractRole("token-no-userid")).thenReturn("USER");
        when(jwtUtil.extractUserId("token-no-userid")).thenReturn(null);

        Mono<Void> result = authenticationFilter.filter(exchange, filterChain);
        result.block();

        assertEquals(HttpStatus.UNAUTHORIZED, exchange.getResponse().getStatusCode());
        verify(filterChain, never()).filter(any());
    }

    // 5. Negative userId claim returns 401
    @Test
    void testNegativeUserIdClaim_Returns401() {
        MockServerHttpRequest request = MockServerHttpRequest
                .get("/api/products")
                .header(HttpHeaders.AUTHORIZATION, "Bearer token-neg-userid")
                .build();
        MockServerWebExchange exchange = MockServerWebExchange.from(request);

        when(jwtUtil.isTokenValid("token-neg-userid")).thenReturn(true);
        when(jwtUtil.extractUsername("token-neg-userid")).thenReturn("john");
        when(jwtUtil.extractRole("token-neg-userid")).thenReturn("USER");
        when(jwtUtil.extractUserId("token-neg-userid")).thenReturn(-5L);

        Mono<Void> result = authenticationFilter.filter(exchange, filterChain);
        result.block();

        assertEquals(HttpStatus.UNAUTHORIZED, exchange.getResponse().getStatusCode());
        verify(filterChain, never()).filter(any());
    }

    // 6. Missing username claim returns 401
    @Test
    void testMissingUsernameClaim_Returns401() {
        MockServerHttpRequest request = MockServerHttpRequest
                .get("/api/products")
                .header(HttpHeaders.AUTHORIZATION, "Bearer token-no-user")
                .build();
        MockServerWebExchange exchange = MockServerWebExchange.from(request);

        when(jwtUtil.isTokenValid("token-no-user")).thenReturn(true);
        when(jwtUtil.extractUsername("token-no-user")).thenReturn(null);
        when(jwtUtil.extractRole("token-no-user")).thenReturn("USER");
        when(jwtUtil.extractUserId("token-no-user")).thenReturn(10L);

        Mono<Void> result = authenticationFilter.filter(exchange, filterChain);
        result.block();

        assertEquals(HttpStatus.UNAUTHORIZED, exchange.getResponse().getStatusCode());
        verify(filterChain, never()).filter(any());
    }

    // 7. Blank username claim returns 401
    @Test
    void testBlankUsernameClaim_Returns401() {
        MockServerHttpRequest request = MockServerHttpRequest
                .get("/api/products")
                .header(HttpHeaders.AUTHORIZATION, "Bearer token-blank-user")
                .build();
        MockServerWebExchange exchange = MockServerWebExchange.from(request);

        when(jwtUtil.isTokenValid("token-blank-user")).thenReturn(true);
        when(jwtUtil.extractUsername("token-blank-user")).thenReturn("   ");
        when(jwtUtil.extractRole("token-blank-user")).thenReturn("USER");
        when(jwtUtil.extractUserId("token-blank-user")).thenReturn(10L);

        Mono<Void> result = authenticationFilter.filter(exchange, filterChain);
        result.block();

        assertEquals(HttpStatus.UNAUTHORIZED, exchange.getResponse().getStatusCode());
        verify(filterChain, never()).filter(any());
    }

    // 8. Unsupported role (e.g. GUEST) returns 401
    @Test
    void testUnsupportedRole_Returns401() {
        MockServerHttpRequest request = MockServerHttpRequest
                .get("/api/products")
                .header(HttpHeaders.AUTHORIZATION, "Bearer token-guest")
                .build();
        MockServerWebExchange exchange = MockServerWebExchange.from(request);

        when(jwtUtil.isTokenValid("token-guest")).thenReturn(true);
        when(jwtUtil.extractUsername("token-guest")).thenReturn("guestUser");
        when(jwtUtil.extractRole("token-guest")).thenReturn("GUEST");
        when(jwtUtil.extractUserId("token-guest")).thenReturn(99L);

        Mono<Void> result = authenticationFilter.filter(exchange, filterChain);
        result.block();

        assertEquals(HttpStatus.UNAUTHORIZED, exchange.getResponse().getStatusCode());
        verify(filterChain, never()).filter(any());
    }

    // 9. Null role claim returns 401
    @Test
    void testNullRole_Returns401() {
        MockServerHttpRequest request = MockServerHttpRequest
                .get("/api/products")
                .header(HttpHeaders.AUTHORIZATION, "Bearer token-null-role")
                .build();
        MockServerWebExchange exchange = MockServerWebExchange.from(request);

        when(jwtUtil.isTokenValid("token-null-role")).thenReturn(true);
        when(jwtUtil.extractUsername("token-null-role")).thenReturn("john");
        when(jwtUtil.extractRole("token-null-role")).thenReturn(null);
        when(jwtUtil.extractUserId("token-null-role")).thenReturn(10L);

        Mono<Void> result = authenticationFilter.filter(exchange, filterChain);
        result.block();

        assertEquals(HttpStatus.UNAUTHORIZED, exchange.getResponse().getStatusCode());
        verify(filterChain, never()).filter(any());
    }

    // 10. Public route method restriction: GET /api/auth/register treated as secured, returns 401 without token
    @Test
    void testPublicRouteMethodRestriction_GetOnRegister_Returns401() {
        MockServerHttpRequest request = MockServerHttpRequest
                .get("/api/auth/register")
                .build();
        MockServerWebExchange exchange = MockServerWebExchange.from(request);

        Mono<Void> result = authenticationFilter.filter(exchange, filterChain);
        result.block();

        assertEquals(HttpStatus.UNAUTHORIZED, exchange.getResponse().getStatusCode());
        verify(filterChain, never()).filter(any());
    }

    // 11. Public route allowed: POST /api/auth/register passes without token
    @Test
    void testPublicRoute_PostRegister_Allowed() {
        MockServerHttpRequest request = MockServerHttpRequest
                .post("/api/auth/register")
                .header("X-Gateway-Key", "spoofed-key")
                .build();
        MockServerWebExchange exchange = MockServerWebExchange.from(request);
        when(filterChain.filter(any())).thenReturn(Mono.empty());

        Mono<Void> result = authenticationFilter.filter(exchange, filterChain);
        result.block();

        ArgumentCaptor<ServerWebExchange> captor = ArgumentCaptor.forClass(ServerWebExchange.class);
        verify(filterChain).filter(captor.capture());

        ServerWebExchange forwarded = captor.getValue();
        assertEquals(trustedGatewayKey, forwarded.getRequest().getHeaders().getFirst("X-Gateway-Key"));
    }

    // 12. Public route allowed: POST /api/auth/login passes without token
    @Test
    void testPublicRoute_PostLogin_Allowed() {
        MockServerHttpRequest request = MockServerHttpRequest
                .post("/api/auth/login")
                .build();
        MockServerWebExchange exchange = MockServerWebExchange.from(request);
        when(filterChain.filter(any())).thenReturn(Mono.empty());

        Mono<Void> result = authenticationFilter.filter(exchange, filterChain);
        result.block();

        verify(filterChain).filter(any());
    }

    // 13. Public route allowed: GET /actuator/health passes without token
    @Test
    void testPublicRoute_ActuatorHealth_Allowed() {
        MockServerHttpRequest request = MockServerHttpRequest
                .get("/actuator/health")
                .build();
        MockServerWebExchange exchange = MockServerWebExchange.from(request);
        when(filterChain.filter(any())).thenReturn(Mono.empty());

        Mono<Void> result = authenticationFilter.filter(exchange, filterChain);
        result.block();

        verify(filterChain).filter(any());
    }

    // 14. Public route allowed: GET /actuator/info passes without token
    @Test
    void testPublicRoute_ActuatorInfo_Allowed() {
        MockServerHttpRequest request = MockServerHttpRequest
                .get("/actuator/info")
                .build();
        MockServerWebExchange exchange = MockServerWebExchange.from(request);
        when(filterChain.filter(any())).thenReturn(Mono.empty());

        Mono<Void> result = authenticationFilter.filter(exchange, filterChain);
        result.block();

        verify(filterChain).filter(any());
    }

    // 15. ADMIN modifying inventory: POST /api/inventory succeeds and forwards
    @Test
    void testAdmin_InventoryModification_Success() {
        MockServerHttpRequest request = MockServerHttpRequest
                .post("/api/inventory")
                .header(HttpHeaders.AUTHORIZATION, "Bearer admin-token")
                .build();
        MockServerWebExchange exchange = MockServerWebExchange.from(request);

        when(jwtUtil.isTokenValid("admin-token")).thenReturn(true);
        when(jwtUtil.extractUsername("admin-token")).thenReturn("admin");
        when(jwtUtil.extractRole("admin-token")).thenReturn("ADMIN");
        when(jwtUtil.extractUserId("admin-token")).thenReturn(1L);
        when(filterChain.filter(any())).thenReturn(Mono.empty());

        Mono<Void> result = authenticationFilter.filter(exchange, filterChain);
        result.block();

        verify(filterChain).filter(any());
    }

    // 16. USER modifying inventory: POST /api/inventory returns 403 Forbidden
    @Test
    void testUser_InventoryModification_Forbidden() {
        MockServerHttpRequest request = MockServerHttpRequest
                .post("/api/inventory")
                .header(HttpHeaders.AUTHORIZATION, "Bearer user-token")
                .build();
        MockServerWebExchange exchange = MockServerWebExchange.from(request);

        when(jwtUtil.isTokenValid("user-token")).thenReturn(true);
        when(jwtUtil.extractUsername("user-token")).thenReturn("john");
        when(jwtUtil.extractRole("user-token")).thenReturn("USER");
        when(jwtUtil.extractUserId("user-token")).thenReturn(10L);

        Mono<Void> result = authenticationFilter.filter(exchange, filterChain);
        result.block();

        assertEquals(HttpStatus.FORBIDDEN, exchange.getResponse().getStatusCode());
        verify(filterChain, never()).filter(any());
    }

    // 17. USER placing order: POST /api/orders succeeds and forwards verified X-User-Id
    @Test
    void testUser_OrderPlacement_Success() {
        MockServerHttpRequest request = MockServerHttpRequest
                .post("/api/orders")
                .header(HttpHeaders.AUTHORIZATION, "Bearer user-token")
                .build();
        MockServerWebExchange exchange = MockServerWebExchange.from(request);

        when(jwtUtil.isTokenValid("user-token")).thenReturn(true);
        when(jwtUtil.extractUsername("user-token")).thenReturn("john");
        when(jwtUtil.extractRole("user-token")).thenReturn("USER");
        when(jwtUtil.extractUserId("user-token")).thenReturn(10L);
        when(filterChain.filter(any())).thenReturn(Mono.empty());

        Mono<Void> result = authenticationFilter.filter(exchange, filterChain);
        result.block();

        ArgumentCaptor<ServerWebExchange> captor = ArgumentCaptor.forClass(ServerWebExchange.class);
        verify(filterChain).filter(captor.capture());

        ServerWebExchange forwarded = captor.getValue();
        assertEquals("10", forwarded.getRequest().getHeaders().getFirst("X-User-Id"));
        assertEquals("USER", forwarded.getRequest().getHeaders().getFirst("X-User-Role"));
        assertEquals("john", forwarded.getRequest().getHeaders().getFirst("X-User-Name"));
        assertEquals(trustedGatewayKey, forwarded.getRequest().getHeaders().getFirst("X-Gateway-Key"));
    }

    // 18. USER viewing order: GET /api/orders/42 succeeds and forwards verified X-User-Id
    @Test
    void testUser_OrderViewing_Success() {
        MockServerHttpRequest request = MockServerHttpRequest
                .get("/api/orders/42")
                .header(HttpHeaders.AUTHORIZATION, "Bearer user-token")
                .build();
        MockServerWebExchange exchange = MockServerWebExchange.from(request);

        when(jwtUtil.isTokenValid("user-token")).thenReturn(true);
        when(jwtUtil.extractUsername("user-token")).thenReturn("john");
        when(jwtUtil.extractRole("user-token")).thenReturn("USER");
        when(jwtUtil.extractUserId("user-token")).thenReturn(10L);
        when(filterChain.filter(any())).thenReturn(Mono.empty());

        Mono<Void> result = authenticationFilter.filter(exchange, filterChain);
        result.block();

        ArgumentCaptor<ServerWebExchange> captor = ArgumentCaptor.forClass(ServerWebExchange.class);
        verify(filterChain).filter(captor.capture());

        ServerWebExchange forwarded = captor.getValue();
        assertEquals("10", forwarded.getRequest().getHeaders().getFirst("X-User-Id"));
    }

    // 19. USER reading products: GET /api/products succeeds
    @Test
    void testUser_ProductReading_Success() {
        MockServerHttpRequest request = MockServerHttpRequest
                .get("/api/products")
                .header(HttpHeaders.AUTHORIZATION, "Bearer user-token")
                .build();
        MockServerWebExchange exchange = MockServerWebExchange.from(request);

        when(jwtUtil.isTokenValid("user-token")).thenReturn(true);
        when(jwtUtil.extractUsername("user-token")).thenReturn("john");
        when(jwtUtil.extractRole("user-token")).thenReturn("USER");
        when(jwtUtil.extractUserId("user-token")).thenReturn(10L);
        when(filterChain.filter(any())).thenReturn(Mono.empty());

        Mono<Void> result = authenticationFilter.filter(exchange, filterChain);
        result.block();

        verify(filterChain).filter(any());
    }

    // 20. USER modifying products: POST /api/products returns 403 Forbidden
    @Test
    void testUser_ProductModification_Forbidden() {
        MockServerHttpRequest request = MockServerHttpRequest
                .method(HttpMethod.POST, "/api/products")
                .header(HttpHeaders.AUTHORIZATION, "Bearer user-token")
                .build();
        MockServerWebExchange exchange = MockServerWebExchange.from(request);

        when(jwtUtil.isTokenValid("user-token")).thenReturn(true);
        when(jwtUtil.extractUsername("user-token")).thenReturn("john");
        when(jwtUtil.extractRole("user-token")).thenReturn("USER");
        when(jwtUtil.extractUserId("user-token")).thenReturn(10L);

        Mono<Void> result = authenticationFilter.filter(exchange, filterChain);
        result.block();

        assertEquals(HttpStatus.FORBIDDEN, exchange.getResponse().getStatusCode());
        verify(filterChain, never()).filter(any());
    }

    // 21. PROOF OF SECURITY: Forwarded request strips spoofed headers and replaces with trusted values
    @Test
    void testForwardedRequest_SpoofedHeadersReplacedWithTrustedValues() {
        MockServerHttpRequest request = MockServerHttpRequest
                .post("/api/products")
                .header(HttpHeaders.AUTHORIZATION, "Bearer admin-token")
                .header("X-User-Id", "99999")
                .header("X-User-Name", "malicious_hacker")
                .header("X-User-Role", "SUPER_ADMIN")
                .header("X-Gateway-Key", "malicious-internal-key")
                .build();
        MockServerWebExchange exchange = MockServerWebExchange.from(request);

        when(jwtUtil.isTokenValid("admin-token")).thenReturn(true);
        when(jwtUtil.extractUsername("admin-token")).thenReturn("legitimate_admin");
        when(jwtUtil.extractRole("admin-token")).thenReturn("ADMIN");
        when(jwtUtil.extractUserId("admin-token")).thenReturn(1L);
        when(filterChain.filter(any())).thenReturn(Mono.empty());

        Mono<Void> result = authenticationFilter.filter(exchange, filterChain);
        result.block();

        ArgumentCaptor<ServerWebExchange> captor = ArgumentCaptor.forClass(ServerWebExchange.class);
        verify(filterChain).filter(captor.capture());

        ServerWebExchange forwarded = captor.getValue();
        HttpHeaders forwardedHeaders = forwarded.getRequest().getHeaders();

        // Verify that spoofed values were replaced with verified claims and trusted gateway key
        assertEquals("1", forwardedHeaders.getFirst("X-User-Id"), "X-User-Id must be replaced with verified claim");
        assertEquals("legitimate_admin", forwardedHeaders.getFirst("X-User-Name"), "X-User-Name must be replaced with verified claim");
        assertEquals("ADMIN", forwardedHeaders.getFirst("X-User-Role"), "X-User-Role must be replaced with verified claim");
        assertEquals(trustedGatewayKey, forwardedHeaders.getFirst("X-Gateway-Key"), "X-Gateway-Key must be replaced with trusted key");
    }
}
