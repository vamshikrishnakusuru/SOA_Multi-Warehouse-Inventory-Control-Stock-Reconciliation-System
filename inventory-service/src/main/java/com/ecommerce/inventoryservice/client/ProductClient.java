package com.ecommerce.inventoryservice.client;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import com.ecommerce.inventoryservice.dto.ProductDto;
import com.ecommerce.inventoryservice.exception.ProductNotFoundException;

@Component
public class ProductClient {

    private static final Logger log = LoggerFactory.getLogger(ProductClient.class);

    private final RestClient restClient;
    private final String productServiceUrl;

    public ProductClient(
            @Qualifier("loadBalancedRestClientBuilder") RestClient.Builder restClientBuilder,
            @Value("${product.service.base-url:http://product-service}") String productServiceUrl,
            @Value("${internal.gateway.key:${INTERNAL_GATEWAY_KEY:}}") String gatewayKey) {
        this.restClient = restClientBuilder
                .defaultHeader("X-Gateway-Key", gatewayKey)
                .build();
        this.productServiceUrl = productServiceUrl;
    }

    public ProductDto getProductById(Long productId) {
        try {
            return restClient.get()
                    .uri(productServiceUrl + "/api/products/{productId}", productId)
                    .retrieve()
                    .onStatus(status -> status.value() == 404, (request, response) -> {
                        throw new ProductNotFoundException("Product not found with id: " + productId);
                    })
                    .body(ProductDto.class);
        } catch (ProductNotFoundException e) {
            throw e;
        } catch (Exception e) {
            log.warn("Error calling Product Service for product id {}: {}", productId, e.getMessage());
            throw new RuntimeException("Product Service communication error: " + e.getMessage());
        }
    }
}
