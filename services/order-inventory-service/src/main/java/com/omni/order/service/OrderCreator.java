package com.omni.order.service;


import com.omni.order.entity.Order;
import com.omni.order.entity.OrderItem;
import com.omni.order.entity.OrderStatus;
import com.omni.order.repository.OrderHistoryRepository;
import com.omni.order.repository.OrderItemRepository;
import com.omni.order.repository.OrderRepository;
import com.omni.order.repository.CartRepository;
import com.omni.order.client.CatalogClient.SkuInfo;
import com.omni.order.service.InventoryService.Line;
import com.omni.order.dto.OrderDtos.ShippingAddress;
import com.omni.order.repository.OrderHistoryRepository.Actor;
import com.omni.order.repository.SagaRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Phần chạy trong MỘT transaction của việc đặt hàng:
 * tạo đơn + snapshot dòng hàng + giữ kho + lịch sử + saga + outbox order.created (+ xóa giỏ).
 * Bất kỳ bước nào lỗi (vd. hết hàng) → rollback toàn bộ: không có đơn "ma", không giữ kho dở dang,
 * không phát event cho đơn không tồn tại.
 */
@Component
public class OrderCreator {

    private static final String CODE_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"; // bỏ I, O, 0, 1 dễ nhầm
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("yyyyMMdd")
            .withZone(ZoneId.of("Asia/Ho_Chi_Minh"));

    public record NewOrder(UUID customerId, String contactEmail, String idempotencyKey, String requestHash,
                           ShippingAddress address, String note, List<Line> lines, Map<UUID, SkuInfo> skus,
                           boolean fromCart) {
    }

    private final OrderRepository orders;
    private final OrderItemRepository items;
    private final InventoryService inventory;
    private final OrderHistoryRepository history;
    private final SagaRepository sagas;
    private final OrderEvents events;
    private final CartRepository carts;
    private final ObjectMapper objectMapper;
    private final Duration reservationTtl;

    public OrderCreator(OrderRepository orders, OrderItemRepository items, InventoryService inventory,
                        OrderHistoryRepository history, SagaRepository sagas, OrderEvents events,
                        CartRepository carts, ObjectMapper objectMapper,
                        @Value("${omni.order.reservation-ttl}") Duration reservationTtl) {
        this.orders = orders;
        this.items = items;
        this.inventory = inventory;
        this.history = history;
        this.sagas = sagas;
        this.events = events;
        this.carts = carts;
        this.objectMapper = objectMapper;
        this.reservationTtl = reservationTtl;
    }

    @Transactional
    public UUID create(NewOrder req) {
        Instant now = Instant.now();
        Order o = new Order();
        o.setOrderCode(newOrderCode(now));
        o.setCustomerId(req.customerId());
        o.setStatus(OrderStatus.PENDING);
        o.setPaymentStatus("PENDING");
        o.setContactEmail(req.contactEmail());
        o.setNote(req.note());
        o.setIdempotencyKey(req.idempotencyKey());
        o.setRequestHash(req.requestHash());
        o.setReservationExpiresAt(now.plus(reservationTtl));
        ShippingAddress a = req.address();
        o.setShipRecipientName(a.recipientName().trim());
        o.setShipPhone(a.phone().trim());
        o.setShipAddressLine(a.addressLine().trim());
        o.setShipWard(a.ward().trim());
        o.setShipDistrict(a.district().trim());
        o.setShipProvince(a.province().trim());

        // Snapshot giá/tên tại thời điểm mua; tổng tiền tính ở server, không tin số client gửi
        List<OrderItem> lineItems = new ArrayList<>();
        long subtotal = 0;
        for (Line line : req.lines()) {
            SkuInfo sku = req.skus().get(line.skuId());
            OrderItem item = new OrderItem();
            item.setSkuId(sku.skuId());
            item.setSkuCode(sku.skuCode());
            item.setProductId(sku.productId());
            item.setProductName(sku.productName());
            item.setVariantAttributes(objectMapper.writeValueAsString(sku.attributes() == null ? Map.of() : sku.attributes()));
            item.setImageUrl(sku.imageUrl());
            item.setUnitPrice(sku.price());
            item.setQuantity(line.quantity());
            item.setLineTotal(Math.multiplyExact(sku.price(), (long) line.quantity()));
            subtotal = Math.addExact(subtotal, item.getLineTotal());
            lineItems.add(item);
        }
        o.setSubtotal(subtotal);
        o.setGrandTotal(subtotal); // giảm giá, thuế, phí ship = 0 (đã chốt phạm vi)
        orders.saveAndFlush(o);

        lineItems.forEach(i -> i.setOrderId(o.getId()));
        items.saveAllAndFlush(lineItems);

        // Giữ kho — hết hàng thì ném INVENTORY_INSUFFICIENT → rollback toàn bộ đơn
        inventory.reserveForOrder(o.getId(), req.lines(), o.getReservationExpiresAt());

        history.record(o.getId(), null, OrderStatus.PENDING, "Đặt hàng, đã giữ kho", Actor.CUSTOMER, req.customerId());
        sagas.start(o.getId(), "AWAITING_PAYMENT");
        events.created(o, lineItems);
        if (req.fromCart()) {
            carts.removeAll(req.customerId(), req.lines().stream().map(Line::skuId).toList());
        }
        return o.getId();
    }

    /** ORD-20261109-8F3K2Q: ngày theo giờ VN + 6 ký tự ngẫu nhiên, không chứa thông tin cá nhân. */
    private static String newOrderCode(Instant now) {
        StringBuilder sb = new StringBuilder("ORD-").append(DAY.format(now)).append('-');
        for (int i = 0; i < 6; i++) {
            sb.append(CODE_ALPHABET.charAt(RANDOM.nextInt(CODE_ALPHABET.length())));
        }
        return sb.toString();
    }
}
