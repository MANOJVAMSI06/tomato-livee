package com.tomatolive.order;

import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface OrderRepository extends JpaRepository<Order, String> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT o FROM Order o WHERE o.id = :id")
    Optional<Order> findByIdForUpdate(@Param("id") String id);

    List<Order> findByCustomerIdOrderByPlacedAtDesc(String customerId, Pageable pageable);

    Optional<Order> findFirstByCustomerIdOrderByPlacedAtDesc(String customerId);

    List<Order> findByRestaurantIdOrderByPlacedAtDesc(String restaurantId, Pageable pageable);

    List<Order> findByRiderIdAndStatusInOrderByAssignedAtDesc(String riderId, Collection<OrderStatus> statuses);

    List<Order> findByRiderIdOrderByPlacedAtDesc(String riderId, Pageable pageable);

    List<Order> findByStatusAndRiderIdIsNullOrderByReadyAtAsc(OrderStatus status);

    List<Order> findByStatusIn(Collection<OrderStatus> statuses);

    long countByStatus(OrderStatus status);

    long countByStatusAndRiderIdIsNull(OrderStatus status);

    long countByStatusIn(Collection<OrderStatus> statuses);

    long countByRiderIdAndStatusIn(String riderId, Collection<OrderStatus> statuses);
}
