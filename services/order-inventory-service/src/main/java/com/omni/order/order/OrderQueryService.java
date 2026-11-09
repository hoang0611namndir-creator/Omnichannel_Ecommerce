package com.omni.order.order;

import com.omni.common.api.BusinessException;
import com.omni.common.api.PageResponse;
import com.omni.order.OrderErrorCode;
import com.omni.order.order.OrderDtos.ItemResponse;
import com.omni.order.order.OrderDtos.OrderDetail;
import com.omni.order.order.OrderDtos.OrderSummary;
import com.omni.order.order.OrderDtos.ShippingAddress;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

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
