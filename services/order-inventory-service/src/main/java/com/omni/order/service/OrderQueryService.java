package com.omni.order.service;


import com.omni.order.entity.Order;
import com.omni.order.entity.OrderItem;
import com.omni.order.entity.OrderStatus;
import com.omni.order.repository.OrderHistoryRepository;
import com.omni.order.repository.OrderItemRepository;
import com.omni.order.repository.OrderRepository;
import com.omni.common.api.BusinessException;
import com.omni.common.api.PageResponse;
import com.omni.order.exception.OrderErrorCode;
import com.omni.order.dto.OrderDtos.ItemResponse;
import com.omni.order.dto.OrderDtos.OrderDetail;
import com.omni.order.dto.OrderDtos.OrderSummary;
import com.omni.order.dto.OrderDtos.ShippingAddress;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import jakarta.persistence.criteria.Predicate;
import org.springframework.data.jpa.domain.Specification;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
public class OrderQueryService {

    private static final TypeReference<LinkedHashMap<String, Object>> MAP = new TypeReference<>() {
    };

    private final OrderRepository orders;
    private final OrderItemRepository items;
    private final OrderHistoryRepository history;
    private final ObjectMapper objectMapper;

    public OrderQueryService(OrderRepository orders, OrderItemRepository items, OrderHistoryRepository history,
                             ObjectMapper objectMapper) {
        this.orders = orders;
        this.items = items;
        this.history = history;
        this.objectMapper = objectMapper;
    }

    /** customerId != null → chỉ cho xem đơn của chính mình (đơn người khác trả 404, không lộ là có tồn tại). */
    @Transactional(readOnly = true)
    public OrderDetail detail(UUID orderId, UUID customerId) {
        Order o = orders.findById(orderId)
                .filter(x -> customerId == null || x.getCustomerId().equals(customerId))
                .orElseThrow(() -> new BusinessException(OrderErrorCode.ORDER_NOT_FOUND));
        return toDetail(o);
    }

    @Transactional(readOnly = true)
    public boolean isOwner(UUID orderId, UUID userId) {
        return orders.findById(orderId).map(o -> o.getCustomerId().equals(userId)).orElse(false);
    }

    @Transactional(readOnly = true)
    public OrderDetail toDetail(Order o) {
        List<ItemResponse> lines = items.findByOrderId(o.getId()).stream().map(this::toItem).toList();
        return new OrderDetail(o.getId(), o.getOrderCode(), o.getStatus(), o.getPaymentStatus(), o.getSubtotal(),
                o.getDiscountTotal(), o.getTaxTotal(), o.getShippingFee(), o.getGrandTotal(), o.getCurrency(),
                new ShippingAddress(o.getShipRecipientName(), o.getShipPhone(), o.getShipAddressLine(),
                        o.getShipWard(), o.getShipDistrict(), o.getShipProvince()),
                o.getContactEmail(), o.getNote(), lines, o.getReservationExpiresAt(), o.getCreatedAt(),
                o.getConfirmedAt(), o.getCancelledAt(), o.getCancelReason(), history.find(o.getId()));
    }

    @Transactional(readOnly = true)
    public PageResponse<OrderSummary> mine(UUID customerId, int page, int size) {
        return toPage(orders.findByCustomerId(customerId, pageRequest(page, size)), page, size);
    }

    @Transactional(readOnly = true)
    public PageResponse<OrderSummary> all(OrderStatus status, int page, int size) {
        Page<Order> result = status == null ? orders.findAll(pageRequest(page, size))
                : orders.findByStatus(status, pageRequest(page, size));
        return toPage(result, page, size);
    }

    /** Bộ lọc của nhân viên vận hành (FR-ORD-013). Mọi trường đều tùy chọn. */
    public record SearchCriteria(OrderStatus status, String code, UUID customerId, String email,
                                 Instant from, Instant to) {
    }

    /**
     * Tìm đơn cho ORDER_STAFF/ADMIN: theo trạng thái, mã đơn (chứa chuỗi, không phân biệt hoa thường),
     * khách hàng (customerId hoặc email liên hệ), khoảng thời gian tạo [from, to).
     */
    @Transactional(readOnly = true)
    public PageResponse<OrderSummary> search(SearchCriteria c, int page, int size) {
        Specification<Order> spec = (root, q, cb) -> {
            List<Predicate> ps = new ArrayList<>();
            if (c.status() != null) {
                ps.add(cb.equal(root.get("status"), c.status()));
            }
            if (c.code() != null && !c.code().isBlank()) {
                ps.add(cb.like(cb.upper(root.get("orderCode")), "%" + escape(c.code().trim().toUpperCase()) + "%", '\\'));
            }
            if (c.customerId() != null) {
                ps.add(cb.equal(root.get("customerId"), c.customerId()));
            }
            if (c.email() != null && !c.email().isBlank()) {
                ps.add(cb.like(cb.lower(root.get("contactEmail")), "%" + escape(c.email().trim().toLowerCase()) + "%", '\\'));
            }
            if (c.from() != null) {
                ps.add(cb.greaterThanOrEqualTo(root.get("createdAt"), c.from()));
            }
            if (c.to() != null) {
                ps.add(cb.lessThan(root.get("createdAt"), c.to()));
            }
            return cb.and(ps.toArray(Predicate[]::new));
        };
        return toPage(orders.findAll(spec, pageRequest(page, size)), page, size);
    }

    private static String escape(String s) {
        return s.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }

    private PageResponse<OrderSummary> toPage(Page<Order> result, int page, int size) {
        Map<UUID, List<OrderItem>> byOrder = items.findByOrderIdIn(result.map(Order::getId).getContent())
                .stream().collect(Collectors.groupingBy(OrderItem::getOrderId));
        List<OrderSummary> list = result.getContent().stream().map(o -> {
            List<OrderItem> its = byOrder.getOrDefault(o.getId(), List.of());
            OrderItem first = its.isEmpty() ? null : its.getFirst();
            return new OrderSummary(o.getId(), o.getOrderCode(), o.getStatus(), o.getPaymentStatus(),
                    o.getGrandTotal(), o.getCurrency(), its.stream().mapToInt(OrderItem::getQuantity).sum(),
                    first == null ? null : first.getProductName(), first == null ? null : first.getImageUrl(),
                    o.getCreatedAt());
        }).toList();
        return PageResponse.of(list, page, size, result.getTotalElements());
    }

    private ItemResponse toItem(OrderItem i) {
        return new ItemResponse(i.getSkuId(), i.getSkuCode(), i.getProductId(), i.getProductName(),
                objectMapper.readValue(i.getVariantAttributes(), MAP), i.getImageUrl(), i.getUnitPrice(),
                i.getQuantity(), i.getLineTotal());
    }

    private static PageRequest pageRequest(int page, int size) {
        return PageRequest.of(page, size, Sort.by(Sort.Direction.DESC, "createdAt"));
    }
}
