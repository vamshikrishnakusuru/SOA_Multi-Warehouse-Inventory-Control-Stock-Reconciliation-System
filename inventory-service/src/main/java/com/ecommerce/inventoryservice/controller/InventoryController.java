package com.ecommerce.inventoryservice.controller;

import java.util.List;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.ecommerce.inventoryservice.dto.InventoryRequest;
import com.ecommerce.inventoryservice.dto.StockCheckRequest;
import com.ecommerce.inventoryservice.dto.StockCheckResponse;
import com.ecommerce.inventoryservice.dto.StockCompensateRequest;
import com.ecommerce.inventoryservice.dto.StockCompensateResponse;
import com.ecommerce.inventoryservice.dto.StockReduceRequest;
import com.ecommerce.inventoryservice.dto.StockReduceResponse;
import com.ecommerce.inventoryservice.entity.Inventory;
import com.ecommerce.inventoryservice.service.InventoryService;

import jakarta.validation.Valid;

@RestController
@RequestMapping("/api/inventory")
public class InventoryController {

    private final InventoryService inventoryService;

    public InventoryController(InventoryService inventoryService) {
        this.inventoryService = inventoryService;
    }

    // Add or update stock for a product in a warehouse
    @PostMapping
    public ResponseEntity<Inventory> addOrUpdateStock(
            @Valid @RequestBody InventoryRequest request) {

        Inventory inventory = inventoryService.addOrUpdateStock(request);
        return new ResponseEntity<>(inventory, HttpStatus.CREATED);
    }

    // Get inventory across all warehouses for a given product
    @GetMapping("/product/{productId}")
    public ResponseEntity<List<Inventory>> getInventoryByProductId(
            @PathVariable Long productId) {

        List<Inventory> inventoryList = inventoryService.getInventoryByProductId(productId);
        return ResponseEntity.ok(inventoryList);
    }

    // Check stock availability
    @PostMapping("/check")
    public ResponseEntity<StockCheckResponse> checkStock(
            @Valid @RequestBody StockCheckRequest request) {

        StockCheckResponse response = inventoryService.checkStock(request);
        return ResponseEntity.ok(response);
    }

    // Atomically reduce stock
    @PostMapping("/reduce")
    public ResponseEntity<StockReduceResponse> reduceStock(
            @Valid @RequestBody StockReduceRequest request) {

        StockReduceResponse response = inventoryService.reduceStock(request);
        return ResponseEntity.ok(response);
    }

    // Idempotent Saga compensation: restore stock on failure
    @PostMapping("/compensate")
    public ResponseEntity<StockCompensateResponse> compensateStock(
            @Valid @RequestBody StockCompensateRequest request) {

        StockCompensateResponse response = inventoryService.compensateStock(request);
        return ResponseEntity.ok(response);
    }
}
