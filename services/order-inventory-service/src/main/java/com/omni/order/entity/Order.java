package com.omni.order.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.UuidGenerator;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "orders")
@Getter
@Setter
public class Order {

    @Id
    @GeneratedValue
    @UuidGenerator
    private UUID id;

    @Column(name = "order_code", nullable = false, updatable = false)
    private String orderCode;

    @Column(name = "customer_id", nullable = false, updatable = false)
    private UUID customerId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private OrderStatus status;

    /** Bản sao để hiển thị; nguồn sự thật ở Payment service. */
    @Column(name = "payment_status")
    private String paymentStatus;

    @Column(nullable = false)
    private long subtotal;

    @Column(name = "discount_total", nullable = false)
    private long discountTotal;

    @Column(name = "tax_total", nullable = false)
    private long taxTotal;

    @Column(name = "shipping_fee", nullable = false)
    private long shippingFee;

    @Column(name = "grand_total", nullable = false)
    private long grandTotal;

    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(nullable = false, length = 3)
    private String currency = "VND";

    @Column(name = "ship_recipient_name", nullable = false)
    private String shipRecipientName;

    @Column(name = "ship_phone", nullable = false)
    private String shipPhone;

    @Column(name = "ship_address_line", nullable = false)
    private String shipAddressLine;

    @Column(name = "ship_ward", nullable = false)
    private String shipWard;

    @Column(name = "ship_district", nullable = false)
    private String shipDistrict;

    @Column(name = "ship_province", nullable = false)
    private String shipProvince;

    @Column(name = "contact_email", nullable = false)
    private String contactEmail;

    private String note;

    @Column(name = "idempotency_key", nullable = false, updatable = false)
    private String idempotencyKey;

    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(name = "request_hash", nullable = false, updatable = false, length = 64)
    private String requestHash;

    @Column(name = "reservation_expires_at")
    private Instant reservationExpiresAt;

    @Column(name = "confirmed_at")
    private Instant confirmedAt;

    @Column(name = "cancelled_at")
    private Instant cancelledAt;

    @Column(name = "cancel_reason")
    private String cancelReason;

    @Column(name = "cancelled_by")
    private UUID cancelledBy;

    @Version
    private Long version;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @PrePersist
    void onCreate() {
        Instant now = Instant.now();
        createdAt = now;
        updatedAt = now;
    }

    @PreUpdate
    void onUpdate() {
        updatedAt = Instant.now();
    }
}
