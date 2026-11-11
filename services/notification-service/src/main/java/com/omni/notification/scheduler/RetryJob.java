package com.omni.notification.scheduler;


import com.omni.notification.repository.NotificationRepository;
import com.omni.notification.service.NotificationService;
import com.omni.notification.repository.NotificationRepository.PendingMail;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;

/** Thử gửi lại email lỗi (SMTP chết...) theo next_retry_at, giãn cách tăng dần, tối đa max-attempts lần. */
@Component
public class RetryJob {

    private static final Logger log = LoggerFactory.getLogger(RetryJob.class);

    private final NotificationRepository repo;
    private final NotificationService service;
    private final TransactionTemplate tx;

    public RetryJob(NotificationRepository repo, NotificationService service, PlatformTransactionManager tm) {
        this.repo = repo;
        this.service = service;
        this.tx = new TransactionTemplate(tm);
    }

    @Scheduled(fixedDelayString = "${omni.notification.retry-interval-ms:15000}", initialDelay = 10_000)
    public void run() {
        try {
            tx.executeWithoutResult(status -> {
                List<PendingMail> due = repo.lockDueRetries(20);
                for (PendingMail m : due) {
                    log.info("Thử gửi lại email của event {} (lần {})", m.eventId(), m.attempts() + 1);
                    service.deliver(m.id(), m.recipient(), m.subject(), m.body());
                }
            });
        } catch (RuntimeException e) {
            log.error("RetryJob lỗi", e);
        }
    }
}
