package com.omni.order.service;


import com.omni.order.repository.OrderRepository;
import com.omni.common.api.BusinessException;
import com.omni.common.api.CommonErrorCode;
import com.omni.order.exception.OrderErrorCode;
import com.omni.order.repository.CartRepository;
import com.omni.order.client.CatalogClient;
import com.omni.order.client.CatalogClient.SkuInfo;
import com.omni.order.service.InventoryService.Line;
import com.omni.order.service.OrderCreator.NewOrder;
import com.omni.order.dto.OrderDtos.ItemRequest;
import com.omni.order.dto.OrderDtos.PlaceOrderRequest;
import com.omni.order.dto.OrderDtos.PlaceOrderResult;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Đặt hàng (FR-ORD-001..006) với Idempotency-Key (FR-ORD-002):
 * <ol>
 *   <li>Đã có đơn cùng (khách, key): cùng nội dung → trả lại đơn cũ (không tạo đơn mới, không giữ kho lần 2);
 *       khác nội dung → 409 IDEMPOTENCY_KEY_REUSED.</li>
 *   <li>Lấy giá/trạng thái SKU từ Catalog — NGOÀI transaction (không giữ kết nối DB khi gọi HTTP).</li>
 *   <li>{@link OrderCreator#create} — một transaction duy nhất.</li>
 *   <li>Hai request cùng key chạy song song: unique (customer_id, idempotency_key) chặn cái thứ hai
 *       → bắt lỗi, đọc lại đơn của cái thứ nhất.</li>
 * </ol>
 */
@Service
public class PlaceOrderService {

    private final OrderRepository orders;
    private final OrderCreator creator;
    private final OrderQueryService query;
    private final CatalogClient catalog;
    private final CartRepository carts;
    private final ObjectMapper objectMapper;

    public PlaceOrderService(OrderRepository orders, OrderCreator creator, OrderQueryService query,
                             CatalogClient catalog, CartRepository carts, ObjectMapper objectMapper) {
        this.orders = orders;
        this.creator = creator;
        this.query = query;
        this.catalog = catalog;
        this.carts = carts;
        this.objectMapper = objectMapper;
    }

    public PlaceOrderResult place(UUID customerId, String email, String idempotencyKey, PlaceOrderRequest req) {
        if (idempotencyKey == null || idempotencyKey.isBlank() || idempotencyKey.length() > 100) {
            throw new BusinessException(OrderErrorCode.IDEMPOTENCY_KEY_REQUIRED);
        }
        String key = idempotencyKey.trim();
        String hash = requestHash(req);

        Optional<PlaceOrderResult> replay = replay(customerId, key, hash);
        if (replay.isPresent()) {
            return replay.get();
        }

        boolean fromCart = req.items() == null;
        List<Line> lines = fromCart
                ? merge(carts.lines(customerId).stream().map(l -> new Line(l.skuId(), l.quantity())).toList())
                : merge(req.items().stream().map(i -> new Line(i.skuId(), i.quantity())).toList());
        if (lines.isEmpty()) {
            throw new BusinessException(OrderErrorCode.CART_EMPTY);
        }

        Map<UUID, SkuInfo> skus = catalog.getSkus(lines.stream().map(Line::skuId).toList());
        for (Line line : lines) {
            SkuInfo sku = skus.get(line.skuId());
            if (sku == null || !sku.sellable()) {
                throw new BusinessException(OrderErrorCode.SKU_NOT_AVAILABLE, null, Map.of("skuId", line.skuId()));
            }
            if (line.quantity() > sku.maxOrderQty()) {
                throw new BusinessException(OrderErrorCode.QUANTITY_EXCEEDS_LIMIT,
                        "Tối đa " + sku.maxOrderQty() + " sản phẩm " + sku.skuCode() + " mỗi đơn",
                        Map.of("skuId", line.skuId(), "max", sku.maxOrderQty()));
            }
        }

        try {
            UUID orderId = creator.create(new NewOrder(customerId, email, key, hash, req.shippingAddress(),
                    req.note(), lines, skus, fromCart));
            return new PlaceOrderResult(query.detail(orderId, customerId), false);
        } catch (DataIntegrityViolationException e) {
            // Request trùng key chạy song song đã tạo đơn trước → trả đơn đó
            return replay(customerId, key, hash).orElseThrow(() -> e);
        }
    }

    private Optional<PlaceOrderResult> replay(UUID customerId, String key, String hash) {
        return orders.findByCustomerIdAndIdempotencyKey(customerId, key).map(existing -> {
            if (!existing.getRequestHash().equals(hash)) {
                throw new BusinessException(CommonErrorCode.IDEMPOTENCY_KEY_REUSED);
            }
            return new PlaceOrderResult(query.toDetail(existing), true);
        });
    }

    /** Gộp dòng trùng SKU, sắp theo skuId (thứ tự ổn định). */
    private static List<Line> merge(List<Line> lines) {
        return lines.stream()
                .collect(Collectors.toMap(Line::skuId, Line::quantity, Integer::sum, TreeMap::new))
                .entrySet().stream().map(e -> new Line(e.getKey(), e.getValue())).toList();
    }

    /** SHA-256 của nội dung request đã chuẩn hóa (thứ tự dòng hàng không ảnh hưởng). */
    private String requestHash(PlaceOrderRequest req) {
        Map<String, Object> canonical = new LinkedHashMap<>();
        canonical.put("items", req.items() == null ? "CART" : req.items().stream()
                .collect(Collectors.toMap(i -> i.skuId().toString(), ItemRequest::quantity, Integer::sum, TreeMap::new)));
        canonical.put("address", req.shippingAddress());
        canonical.put("note", req.note() == null ? "" : req.note());
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(objectMapper.writeValueAsString(canonical).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
