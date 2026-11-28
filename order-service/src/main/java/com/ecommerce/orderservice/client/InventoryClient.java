package com.ecommerce.orderservice.client;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import com.ecommerce.orderservice.dto.StockCompensateRequest;
import com.ecommerce.orderservice.dto.StockCompensateResponse;
import com.ecommerce.orderservice.dto.StockReduceRequest;
import com.ecommerce.orderservice.dto.StockReduceResponse;
import com.ecommerce.orderservice.exception.OrderProcessingException;

@Component
public class InventoryClient {

    private static final Logger log = LoggerFactory.getLogger(InventoryClient.class);

    private final RestClient restClient;
    private final String inventoryServiceUrl;

    public InventoryClient(
            @Qualifier("loadBalancedRestClientBuilder") RestClient.Builder restClientBuilder,
            @Value("${inventory.service.base-url:http://inventory-service}") String inventoryServiceUrl,
            @Value("${internal.gateway.key:}") String gatewayKey) {
        this.restClient = restClientBuilder
                .defaultHeader("X-Gateway-Key", gatewayKey)
                .build();
        this.inventoryServiceUrl = inventoryServiceUrl;
    }

    // Authoritative check-and-reduce call to Inventory Service with reduction idempotency key
    public StockReduceResponse reduceStock(Long productId, Long warehouseId, Integer quantity, String reductionKey) {
        try {
            StockReduceRequest request = new StockReduceRequest(productId, warehouseId, quantity, reductionKey);

            return restClient.post()
                    .uri(inventoryServiceUrl + "/api/inventory/reduce")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(request)
                    .retrieve()
                    .body(StockReduceResponse.class);

        } catch (ResourceAccessException e) {
            log.error("Network timeout or connection error contacting Inventory Service during reduction: {}", e.getMessage());
            // UNKNOWN outcome: do not mark order FAILED, keep PENDING for reconciliation
            throw new OrderProcessingException("Inventory communication timed out. Order is pending verification.", 504);
        } catch (RestClientResponseException e) {
            String responseBody = e.getResponseBodyAsString();
            int statusCode = e.getStatusCode().value();
            log.warn("Inventory reduction rejected with status {}: {}", statusCode, responseBody);
            throw new OrderProcessingException(
                    "Stock reduction failed: " + (responseBody.contains("error") ? responseBody : e.getMessage()),
                    statusCode
            );
        } catch (Exception e) {
            log.error("Failed to communicate with Inventory Service: {}", e.getMessage());
            throw new OrderProcessingException("Inventory Service is currently unavailable: " + e.getMessage(), 503);
        }
    }

    public StockReduceResponse reduceStock(Long productId, Long warehouseId, Integer quantity) {
        return reduceStock(productId, warehouseId, quantity, "order-reduce-" + java.util.UUID.randomUUID());
    }

    // Idempotent Saga compensation: restores reserved stock or verifies conclusive non-reduction
    public StockCompensateResponse compensateStock(Long productId, Long warehouseId, Integer quantity, String compensationKey, String reductionKey) {
        try {
            StockCompensateRequest request = new StockCompensateRequest(productId, warehouseId, quantity, compensationKey, reductionKey);

            return restClient.post()
                    .uri(inventoryServiceUrl + "/api/inventory/compensate")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(request)
                    .retrieve()
                    .body(StockCompensateResponse.class);

        } catch (RestClientResponseException e) {
            String responseBody = e.getResponseBodyAsString();
            int statusCode = e.getStatusCode().value();

            // Specific 404 verification: confirms no prior reduction occurred
            if (statusCode == 404 && (responseBody.contains("No prior successful reduction found")
                    || responseBody.contains("Cannot compensate: No prior successful reduction"))) {
                log.info("Conclusive non-reduction verified for reduction key {}: {}", reductionKey, responseBody);
                return new StockCompensateResponse(true, "No prior successful reduction found: order safely cancelled", productId, warehouseId, 0);
            }

            log.error("CRITICAL: Failed to execute compensation for key {}: status {} - {}", compensationKey, statusCode, responseBody);
            throw new OrderProcessingException("Compensation failed with status " + statusCode + ": " + responseBody, statusCode);
        } catch (Exception e) {
            log.error("CRITICAL: Network error during compensation for key {}: {}", compensationKey, e.getMessage());
            throw new OrderProcessingException("Inventory Service unavailable during compensation: " + e.getMessage(), 503);
        }
    }

    public StockCompensateResponse compensateStock(Long productId, Long warehouseId, Integer quantity, String compensationKey) {
        return compensateStock(productId, warehouseId, quantity, compensationKey, compensationKey);
    }
}
