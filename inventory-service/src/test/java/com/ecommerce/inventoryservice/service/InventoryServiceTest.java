package com.ecommerce.inventoryservice.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;

import com.ecommerce.inventoryservice.client.ProductClient;
import com.ecommerce.inventoryservice.dto.InventoryRequest;
import com.ecommerce.inventoryservice.dto.ProductDto;
import com.ecommerce.inventoryservice.dto.StockCheckRequest;
import com.ecommerce.inventoryservice.dto.StockCheckResponse;
import com.ecommerce.inventoryservice.dto.StockCompensateRequest;
import com.ecommerce.inventoryservice.dto.StockCompensateResponse;
import com.ecommerce.inventoryservice.dto.StockReduceRequest;
import com.ecommerce.inventoryservice.dto.StockReduceResponse;
import com.ecommerce.inventoryservice.entity.Inventory;
import com.ecommerce.inventoryservice.entity.InventoryIdempotencyLog;
import com.ecommerce.inventoryservice.exception.InsufficientStockException;
import com.ecommerce.inventoryservice.exception.ProductNotFoundException;
import com.ecommerce.inventoryservice.exception.ResourceNotFoundException;
import com.ecommerce.inventoryservice.repository.InventoryIdempotencyLogRepository;
import com.ecommerce.inventoryservice.repository.InventoryRepository;

@ExtendWith(MockitoExtension.class)
class InventoryServiceTest {

    @Mock
    private InventoryRepository inventoryRepository;

    @Mock
    private InventoryIdempotencyLogRepository idempotencyLogRepository;

    @Mock
    private ProductClient productClient;

    private InventoryService inventoryService;

    @BeforeEach
    void setUp() {
        TransactionTemplate transactionTemplate = new TransactionTemplate() {
            @Override
            public <T> T execute(TransactionCallback<T> action) {
                return action.doInTransaction(new SimpleTransactionStatus());
            }
        };

        inventoryService = new InventoryService(
                inventoryRepository,
                idempotencyLogRepository,
                productClient,
                transactionTemplate
        );
    }

    // 1. Add stock for valid product
    @Test
    void testAddStock_ValidProduct() {
        InventoryRequest request = new InventoryRequest(101L, 1L, 50);
        when(productClient.getProductById(101L)).thenReturn(new ProductDto());
        when(inventoryRepository.findByProductIdAndWarehouseId(101L, 1L)).thenReturn(Optional.empty());

        Inventory savedInventory = new Inventory(101L, 1L, 50);
        savedInventory.setId(1L);
        when(inventoryRepository.save(any(Inventory.class))).thenReturn(savedInventory);

        Inventory result = inventoryService.addOrUpdateStock(request);

        assertNotNull(result);
        assertEquals(101L, result.getProductId());
        assertEquals(50, result.getQuantity());
        verify(productClient).getProductById(101L);
        verify(inventoryRepository).save(any(Inventory.class));
    }

    // 2. Add stock for non-existent product (expect 404)
    @Test
    void testAddStock_ProductNotFound() {
        InventoryRequest request = new InventoryRequest(999L, 1L, 10);
        when(productClient.getProductById(999L)).thenThrow(new ProductNotFoundException("Product not found with id: 999"));

        assertThrows(ProductNotFoundException.class, () -> inventoryService.addOrUpdateStock(request));
        verify(inventoryRepository, never()).save(any(Inventory.class));
    }

    // 3. Update existing stock
    @Test
    void testUpdateExistingStock() {
        InventoryRequest request = new InventoryRequest(101L, 1L, 80);
        Inventory existing = new Inventory(101L, 1L, 50);
        existing.setId(1L);

        when(productClient.getProductById(101L)).thenReturn(new ProductDto());
        when(inventoryRepository.findByProductIdAndWarehouseId(101L, 1L)).thenReturn(Optional.of(existing));
        when(inventoryRepository.save(existing)).thenReturn(existing);

        Inventory result = inventoryService.addOrUpdateStock(request);

        assertNotNull(result);
        assertEquals(80, result.getQuantity());
        verify(inventoryRepository).save(existing);
    }

    // 4. Get stock across multiple warehouses
    @Test
    void testGetStockByProduct_MultipleWarehouses() {
        Inventory inv1 = new Inventory(101L, 1L, 50);
        Inventory inv2 = new Inventory(101L, 2L, 30);
        when(inventoryRepository.findByProductId(101L)).thenReturn(List.of(inv1, inv2));

        List<Inventory> list = inventoryService.getInventoryByProductId(101L);

        assertEquals(2, list.size());
        verify(inventoryRepository).findByProductId(101L);
    }

    // 5. Check stock: sufficient returns available=true
    @Test
    void testCheckStock_Sufficient() {
        StockCheckRequest request = new StockCheckRequest(101L, 1L, 10);
        Inventory inv = new Inventory(101L, 1L, 50);
        when(inventoryRepository.findByProductIdAndWarehouseId(101L, 1L)).thenReturn(Optional.of(inv));

        StockCheckResponse response = inventoryService.checkStock(request);

        assertTrue(response.isAvailable());
        assertEquals(10, response.getRequestedQuantity());
        assertEquals(50, response.getAvailableQuantity());
    }

    // 6. Check stock: insufficient returns available=false
    @Test
    void testCheckStock_Insufficient() {
        StockCheckRequest request = new StockCheckRequest(101L, 1L, 60);
        Inventory inv = new Inventory(101L, 1L, 50);
        when(inventoryRepository.findByProductIdAndWarehouseId(101L, 1L)).thenReturn(Optional.of(inv));

        StockCheckResponse response = inventoryService.checkStock(request);

        assertFalse(response.isAvailable());
        assertEquals(60, response.getRequestedQuantity());
        assertEquals(50, response.getAvailableQuantity());
    }

    // 7. Reduce stock: successful atomic reduction
    @Test
    void testReduceStock_SuccessAtomic() {
        StockReduceRequest request = new StockReduceRequest(101L, 1L, 5, "idemp-reduce-1");
        when(idempotencyLogRepository.existsByIdempotencyKey("idemp-reduce-1")).thenReturn(false);
        when(inventoryRepository.reduceStockAtomically(101L, 1L, 5)).thenReturn(1);

        Inventory remaining = new Inventory(101L, 1L, 45);
        when(inventoryRepository.findByProductIdAndWarehouseId(101L, 1L)).thenReturn(Optional.of(remaining));

        StockReduceResponse response = inventoryService.reduceStock(request);

        assertNotNull(response);
        assertTrue(response.isSuccess());
        assertEquals(45, response.getRemainingStock());
        verify(idempotencyLogRepository).saveAndFlush(any(InventoryIdempotencyLog.class));
    }

    // 8. Reduce stock: insufficient stock throws InsufficientStockException
    @Test
    void testReduceStock_InsufficientStock() {
        StockReduceRequest request = new StockReduceRequest(101L, 1L, 55, "idemp-reduce-2");
        when(idempotencyLogRepository.existsByIdempotencyKey("idemp-reduce-2")).thenReturn(false);
        when(inventoryRepository.reduceStockAtomically(101L, 1L, 55)).thenReturn(0);

        Inventory existing = new Inventory(101L, 1L, 50);
        when(inventoryRepository.findByProductIdAndWarehouseId(101L, 1L)).thenReturn(Optional.of(existing));

        assertThrows(InsufficientStockException.class, () -> inventoryService.reduceStock(request));
    }

    // 9. Reduce stock: duplicate idempotency key returns success without double deduction
    @Test
    void testReduceStock_DuplicateIdempotencyKey() {
        StockReduceRequest request = new StockReduceRequest(101L, 1L, 5, "idemp-reduce-dup");
        when(idempotencyLogRepository.existsByIdempotencyKey("idemp-reduce-dup")).thenReturn(true);

        Inventory current = new Inventory(101L, 1L, 45);
        when(inventoryRepository.findByProductIdAndWarehouseId(101L, 1L)).thenReturn(Optional.of(current));

        StockReduceResponse response = inventoryService.reduceStock(request);

        assertNotNull(response);
        assertTrue(response.isSuccess());
        assertEquals("Already processed (idempotent duplicate)", response.getMessage());
        assertEquals(45, response.getRemainingStock());
        verify(inventoryRepository, never()).reduceStockAtomically(any(), any(), any());
    }

    // 10. Compensate stock: successful restoration
    @Test
    void testCompensateStock_Success() {
        StockCompensateRequest request = new StockCompensateRequest(101L, 1L, 5, "comp-key-1", "orig-reduce-1");
        when(idempotencyLogRepository.existsByIdempotencyKey("comp-key-1")).thenReturn(false);
        when(idempotencyLogRepository.existsByActionTypeAndOriginalReductionKey("COMPENSATE", "orig-reduce-1")).thenReturn(false);

        InventoryIdempotencyLog priorReduction = new InventoryIdempotencyLog(
                "orig-reduce-1", "REDUCE", null, 101L, 1L, 5, LocalDateTime.now()
        );
        when(idempotencyLogRepository.findByIdempotencyKey("orig-reduce-1")).thenReturn(Optional.of(priorReduction));
        when(inventoryRepository.findByProductIdAndWarehouseId(101L, 1L)).thenReturn(Optional.of(new Inventory(101L, 1L, 45)));
        when(inventoryRepository.restoreStockAtomically(101L, 1L, 5)).thenReturn(1);

        StockCompensateResponse response = inventoryService.compensateStock(request);

        assertNotNull(response);
        assertTrue(response.isSuccess());
        assertEquals("Stock compensated successfully", response.getMessage());
        assertEquals(5, response.getRestoredQuantity());
        verify(inventoryRepository).restoreStockAtomically(101L, 1L, 5);
        verify(idempotencyLogRepository).saveAndFlush(any(InventoryIdempotencyLog.class));
    }

    // 11. Compensate stock: without valid previous reduction is rejected
    @Test
    void testCompensateStock_WithoutValidPreviousReduction_Rejected() {
        StockCompensateRequest request = new StockCompensateRequest(101L, 1L, 5, "comp-key-invalid", "unknown-reduction");
        when(idempotencyLogRepository.existsByIdempotencyKey("comp-key-invalid")).thenReturn(false);
        when(idempotencyLogRepository.existsByActionTypeAndOriginalReductionKey("COMPENSATE", "unknown-reduction")).thenReturn(false);
        when(idempotencyLogRepository.findByIdempotencyKey("unknown-reduction")).thenReturn(Optional.empty());

        assertThrows(ResourceNotFoundException.class, () -> inventoryService.compensateStock(request));
        verify(inventoryRepository, never()).restoreStockAtomically(any(), any(), any());
    }

    // 12. Compensate stock: duplicate compensation key returns success without double restoration
    @Test
    void testCompensateStock_DuplicateCompensationKey() {
        StockCompensateRequest request = new StockCompensateRequest(101L, 1L, 5, "comp-key-dup", "orig-reduce-1");
        when(idempotencyLogRepository.existsByIdempotencyKey("comp-key-dup")).thenReturn(true);

        StockCompensateResponse response = inventoryService.compensateStock(request);

        assertNotNull(response);
        assertTrue(response.isSuccess());
        assertEquals("Already compensated (idempotent duplicate)", response.getMessage());
        verify(inventoryRepository, never()).restoreStockAtomically(any(), any(), any());
    }
}
