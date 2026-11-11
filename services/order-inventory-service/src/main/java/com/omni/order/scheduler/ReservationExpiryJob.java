package com.omni.order.scheduler;


import com.omni.order.entity.Order;
import com.omni.order.repository.OrderRepository;
import com.omni.order.service.OrderLifecycleService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.List;

/**
 * FR-INV-011: quét đơn PENDING quá hạn giữ kho → hủy + nhả kho (hành động bù của Saga).
 * Mỗi lần xử lý tối đa 50 đơn trong 1 transaction; SKIP LOCKED để nhiều instance không xử lý trùng.
 */
@Component
public class ReservationExpiryJob {

    private static final Logger log = LoggerFactory.getLogger(ReservationExpiryJob.class);
    private static final int BATCH = 50;

    private final OrderRepository orders;
    private final OrderLifecycleService lifecycle;
    private final TransactionTemplate tx;

    public ReservationExpiryJob(OrderRepository orders, OrderLifecycleService lifecycle,
                                PlatformTransactionManager transactionManager) {
        this.orders = orders;
        this.lifecycle = lifecycle;
        this.tx = new TransactionTemplate(transactionManager);
    }

    @Scheduled(fixedDelayString = "${omni.order.expiry-scan-interval-ms:30000}", initialDelay = 10_000)
    public void run() {
        try {
            Integer count = tx.execute(status -> {
                List<Order> expired = orders.lockExpired(Instant.now(), PageRequest.of(0, BATCH));
                expired.forEach(lifecycle::expire);
                return expired.size();
            });
            if (count != null && count > 0) {
                log.info("Đã hủy {} đơn quá hạn giữ kho", count);
            }
        } catch (RuntimeException e) {
            log.error("Job hết hạn giữ kho lỗi", e);
        }
    }
}
