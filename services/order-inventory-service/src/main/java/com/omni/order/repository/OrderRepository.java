package com.omni.order.repository;


import com.omni.order.entity.Order;
import com.omni.order.entity.OrderStatus;
import jakarta.persistence.LockModeType;
import jakarta.persistence.QueryHint;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.QueryHints;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface OrderRepository extends JpaRepository<Order, UUID>, JpaSpecificationExecutor<Order> {

    Optional<Order> findByCustomerIdAndIdempotencyKey(UUID customerId, String idempotencyKey);

    Page<Order> findByCustomerId(UUID customerId, Pageable pageable);

    Page<Order> findByStatus(OrderStatus status, Pageable pageable);

    /**
     * Khóa dòng đơn hàng (SELECT ... FOR UPDATE): mọi thay đổi trạng thái (khách hủy, thanh toán về,
     * job hết hạn) đều đi qua đây nên không thể chạy chồng lên nhau.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select o from Order o where o.id = :id")
    Optional<Order> lockById(@Param("id") UUID id);

    /** Đơn PENDING quá hạn giữ kho; SKIP LOCKED để nhiều instance chạy job không giẫm chân nhau. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @QueryHints(@QueryHint(name = "jakarta.persistence.lock.timeout", value = "-2"))
    @Query("""
            select o from Order o
            where o.status = com.omni.order.entity.OrderStatus.PENDING and o.reservationExpiresAt < :now
            order by o.reservationExpiresAt
            """)
    List<Order> lockExpired(@Param("now") Instant now, Pageable pageable);
}
