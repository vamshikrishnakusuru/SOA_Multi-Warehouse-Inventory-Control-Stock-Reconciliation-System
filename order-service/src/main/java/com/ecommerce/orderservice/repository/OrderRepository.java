package com.ecommerce.orderservice.repository;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.ecommerce.orderservice.entity.Order;
import com.ecommerce.orderservice.entity.OrderStatus;

public interface OrderRepository extends JpaRepository<Order, Long> {

    List<Order> findByUserId(Long userId);

    Optional<Order> findByIdempotencyKey(String idempotencyKey);

    Optional<Order> findByCompensationKey(String compensationKey);

    @Query("SELECT o FROM Order o WHERE o.status = :status AND (o.leaseExpiresAt IS NULL OR o.leaseExpiresAt < :now)")
    List<Order> findStaleOrders(@Param("status") OrderStatus status, @Param("now") LocalDateTime now);

    @Modifying
    @Query("UPDATE Order o SET o.leaseOwner = :newOwner, o.leaseExpiresAt = :newExpiresAt, o.updatedAt = :now " +
           "WHERE o.orderId = :orderId AND o.status = :expectedStatus AND (o.leaseExpiresAt IS NULL OR o.leaseExpiresAt < :now)")
    int claimLease(@Param("orderId") Long orderId,
                   @Param("expectedStatus") OrderStatus expectedStatus,
                   @Param("newOwner") String newOwner,
                   @Param("newExpiresAt") LocalDateTime newExpiresAt,
                   @Param("now") LocalDateTime now);

    @Modifying
    @Query("UPDATE Order o SET o.status = :newStatus, o.leaseOwner = NULL, o.leaseExpiresAt = NULL, o.updatedAt = :now " +
           "WHERE o.orderId = :orderId AND o.leaseOwner = :leaseOwner AND o.status = :expectedStatus")
    int finalizeOrder(@Param("orderId") Long orderId,
                      @Param("expectedStatus") OrderStatus expectedStatus,
                      @Param("newStatus") OrderStatus newStatus,
                      @Param("leaseOwner") String leaseOwner,
                      @Param("now") LocalDateTime now);

    @Modifying
    @Query("UPDATE Order o SET o.status = :newStatus, o.leaseOwner = NULL, o.leaseExpiresAt = NULL, o.updatedAt = :now " +
           "WHERE o.orderId = :orderId AND o.leaseOwner = :recoveryToken AND o.status = :expectedStatus")
    int finalizeCancelledOrder(@Param("orderId") Long orderId,
                               @Param("expectedStatus") OrderStatus expectedStatus,
                               @Param("newStatus") OrderStatus newStatus,
                               @Param("recoveryToken") String recoveryToken,
                               @Param("now") LocalDateTime now);
}
