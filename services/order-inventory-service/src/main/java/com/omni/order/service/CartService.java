package com.omni.order.service;


import com.omni.order.repository.CartRepository;
import com.omni.common.api.BusinessException;
import com.omni.order.exception.OrderErrorCode;
import com.omni.order.repository.CartRepository.CartLine;
import com.omni.order.client.CatalogClient;
import com.omni.order.client.CatalogClient.SkuInfo;
import com.omni.order.repository.StockRepository.StockLevel;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Giỏ hàng KHÔNG lưu giá: mỗi lần xem giỏ đều lấy giá + trạng thái mới nhất từ Catalog,
 * kèm cảnh báo (hết hàng, ngừng bán, vượt giới hạn) để khách biết trước khi đặt.
 */
@Service
public class CartService {

    static final int MAX_LINES = 50;

    private final CartRepository carts;
    private final CatalogClient catalog;
    private final InventoryService inventory;

    public CartService(CartRepository carts, CatalogClient catalog, InventoryService inventory) {
        this.carts = carts;
        this.catalog = catalog;
        this.inventory = inventory;
    }

    public record CartItemView(UUID skuId, String skuCode, UUID productId, String productName,
                               Map<String, Object> attributes, String imageUrl, long unitPrice, int quantity,
                               long lineTotal, int available, int maxOrderQty, String warning) {
    }

    public record CartView(List<CartItemView> items, int totalQuantity, long subtotal, String currency,
                           boolean checkoutReady) {
    }

    public CartView view(UUID customerId) {
        List<CartLine> lines = carts.lines(customerId);
        if (lines.isEmpty()) {
            return new CartView(List.of(), 0, 0, "VND", false);
        }
        List<UUID> skuIds = lines.stream().map(CartLine::skuId).toList();
        Map<UUID, SkuInfo> infos = catalog.getSkus(skuIds);
        Map<UUID, Integer> available = inventory.levels(skuIds).stream()
                .collect(Collectors.toMap(StockLevel::skuId, StockLevel::available));

        List<CartItemView> items = lines.stream().map(line -> {
            SkuInfo info = infos.get(line.skuId());
            int avail = available.getOrDefault(line.skuId(), 0);
            if (info == null) {
                return new CartItemView(line.skuId(), null, null, null, Map.of(), null, 0, line.quantity(), 0,
                        avail, 0, "Sản phẩm không còn tồn tại");
            }
            String warning = !info.sellable() ? "Sản phẩm đã ngừng bán"
                    : avail <= 0 ? "Hết hàng"
                    : line.quantity() > avail ? "Chỉ còn " + avail + " sản phẩm"
                    : line.quantity() > info.maxOrderQty() ? "Tối đa " + info.maxOrderQty() + " sản phẩm mỗi đơn"
                    : null;
            return new CartItemView(info.skuId(), info.skuCode(), info.productId(), info.productName(),
                    info.attributes(), info.imageUrl(), info.price(), line.quantity(), info.price() * line.quantity(),
                    avail, info.maxOrderQty(), warning);
        }).toList();

        long subtotal = items.stream().mapToLong(CartItemView::lineTotal).sum();
        int totalQty = items.stream().mapToInt(CartItemView::quantity).sum();
        boolean ready = items.stream().allMatch(i -> i.warning() == null);
        return new CartView(items, totalQty, subtotal, "VND", ready);
    }

    /** Đặt số lượng tuyệt đối cho 1 SKU (FE gọi cả khi thêm mới lẫn sửa). */
    public CartView setQuantity(UUID customerId, UUID skuId, int quantity) {
        SkuInfo info = catalog.getSkus(List.of(skuId)).get(skuId);
        if (info == null || !info.sellable()) {
            throw new BusinessException(OrderErrorCode.SKU_NOT_AVAILABLE);
        }
        if (quantity > info.maxOrderQty()) {
            throw new BusinessException(OrderErrorCode.QUANTITY_EXCEEDS_LIMIT,
                    "Tối đa " + info.maxOrderQty() + " sản phẩm mỗi đơn");
        }
        List<CartLine> current = carts.lines(customerId);
        boolean isNew = current.stream().noneMatch(l -> l.skuId().equals(skuId));
        if (isNew && current.size() >= MAX_LINES) {
            throw new BusinessException(OrderErrorCode.QUANTITY_EXCEEDS_LIMIT, "Giỏ hàng tối đa " + MAX_LINES + " sản phẩm");
        }
        carts.setQuantity(customerId, skuId, quantity);
        return view(customerId);
    }

    public CartView remove(UUID customerId, UUID skuId) {
        carts.remove(customerId, skuId);
        return view(customerId);
    }

    public void clear(UUID customerId) {
        carts.clear(customerId);
    }

}
