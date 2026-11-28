package com.ecommerce.productservice.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.ecommerce.productservice.entity.Product;
import com.ecommerce.productservice.exception.ResourceNotFoundException;
import com.ecommerce.productservice.repository.ProductRepository;

@ExtendWith(MockitoExtension.class)
class ProductServiceTest {

    @Mock
    private ProductRepository productRepository;

    private ProductService productService;

    @BeforeEach
    void setUp() {
        productService = new ProductService(productRepository);
    }

    @Test
    void testCreateProduct() {
        Product product = new Product();
        product.setName("Gaming Laptop");
        product.setDescription("High performance laptop");
        product.setPrice(new BigDecimal("1200.00"));
        product.setCategory("Electronics");

        Product savedProduct = new Product();
        savedProduct.setProductId(1L);
        savedProduct.setName("Gaming Laptop");
        savedProduct.setDescription("High performance laptop");
        savedProduct.setPrice(new BigDecimal("1200.00"));
        savedProduct.setCategory("Electronics");

        when(productRepository.save(any(Product.class))).thenReturn(savedProduct);

        Product result = productService.createProduct(product);

        assertNotNull(result);
        assertEquals(1L, result.getProductId());
        assertEquals("Gaming Laptop", result.getName());
        verify(productRepository).save(product);
    }

    @Test
    void testGetAllProducts() {
        Product p1 = new Product();
        p1.setProductId(1L);
        p1.setName("Mouse");

        Product p2 = new Product();
        p2.setProductId(2L);
        p2.setName("Keyboard");

        when(productRepository.findAll()).thenReturn(List.of(p1, p2));

        List<Product> products = productService.getAllProducts();

        assertEquals(2, products.size());
        verify(productRepository).findAll();
    }

    @Test
    void testGetProductById_Success() {
        Product product = new Product();
        product.setProductId(1L);
        product.setName("Monitor");

        when(productRepository.findById(1L)).thenReturn(Optional.of(product));

        Product result = productService.getProductById(1L);

        assertNotNull(result);
        assertEquals(1L, result.getProductId());
        assertEquals("Monitor", result.getName());
    }

    @Test
    void testGetProductById_NotFound() {
        when(productRepository.findById(99L)).thenReturn(Optional.empty());

        assertThrows(ResourceNotFoundException.class, () -> productService.getProductById(99L));
    }

    @Test
    void testUpdateProduct_Success() {
        Product existing = new Product();
        existing.setProductId(1L);
        existing.setName("Old Name");
        existing.setPrice(new BigDecimal("10.00"));

        Product updateInfo = new Product();
        updateInfo.setName("New Name");
        updateInfo.setDescription("New Desc");
        updateInfo.setPrice(new BigDecimal("15.00"));
        updateInfo.setCategory("New Category");

        when(productRepository.findById(1L)).thenReturn(Optional.of(existing));
        when(productRepository.save(any(Product.class))).thenAnswer(invocation -> invocation.getArgument(0));

        Product updated = productService.updateProduct(1L, updateInfo);

        assertNotNull(updated);
        assertEquals("New Name", updated.getName());
        assertEquals(new BigDecimal("15.00"), updated.getPrice());
        verify(productRepository).save(existing);
    }

    @Test
    void testDeleteProduct_Success() {
        Product product = new Product();
        product.setProductId(1L);

        when(productRepository.findById(1L)).thenReturn(Optional.of(product));

        productService.deleteProduct(1L);

        verify(productRepository).delete(product);
    }
}
