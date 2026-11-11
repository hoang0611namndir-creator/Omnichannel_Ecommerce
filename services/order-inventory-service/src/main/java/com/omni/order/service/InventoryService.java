package com.omni.order.service;


import com.omni.order.repository.ReservationRepository;
import com.omni.order.repository.StockRepository;
import com.omni.common.api.BusinessException;
import com.omni.common.audit.AuditLogger;
import com.omni.order.exception.OrderErrorCode;
import com.omni.order.repository.ReservationRepository.Reservation;
import com.omni.order.repository.StockRepository.StockLevel;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Nghiệp vụ tồn kho. Các hàm theo đơn hàng chạy TRONG transaction của đơn (MANDATORY)
 * để "tạo đơn + giữ kho" hoặc "đổi trạng thái đơn + trả kho" luôn thành công/thất bại cùng nhau.
 */
@Service
public class InventoryService {

    public record Line(UUID skuId, int quantity) {
    }

    private final StockRepository stocks;
    private final ReservationRepository reservations;
    private final AuditLogger audit;
    private final AvailabilityEvents availability;

    public InventoryService(StockRepository stocks, ReservationRepository reservations, AuditLogger audit,
                            AvailabilityEvents availability) {
        this.availability = availability;
        this.stocks = stocks;
        this.reservations = reservations;
        this.audit = audit;
    }

    /**
     * Giữ kho cho cả đơn. Khóa dòng stocks theo thứ tự sku_id tăng dần → 2 đơn cùng nhiều SKU
     * không thể khóa chéo nhau (deadlock). Thiếu 1 SKU → ném INVENTORY_INSUFFICIENT → rollback toàn bộ đơn.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void reserveForOrder(UUID orderId, List<Line> lines, Instant expiresAt) {
        UUID wh = stocks.defaultWarehouseId();
        for (Line line : lines.stream().sorted(Comparator.comparing(Line::skuId)).toList()) {
            StockLevel after = stocks.reserve(wh, line.skuId(), line.quantity())
                    .orElseThrow(() -> new BusinessException(OrderErrorCode.INVENTORY_INSUFFICIENT, null,
                            Map.of("skuId", line.skuId(), "requested", line.quantity())));
            UUID reservationId = reservations.insert(orderId, wh, line.skuId(), line.quantity(), expiresAt);
            recordMovement(after, "RESERVE", line.quantity(), "RESERVATION", reservationId.toString(),
                    null, null);
        }
    }

    /** Nhả kho đang giữ. finalStatus: RELEASED hoặc EXPIRED. Gọi lại lần 2 không làm gì (không còn ACTIVE). */
    @Transactional(propagation = Propagation.MANDATORY)
    public void releaseForOrder(UUID orderId, String finalStatus, String reason) {
        for (Reservation r : reservations.lockByOrder(orderId, "ACTIVE")) {
            StockLevel after = stocks.release(r.warehouseId(), r.skuId(), r.quantity())
                    .orElseThrow(() -> new IllegalStateException("Tồn kho lệch khi nhả reservation " + r.id()));
            reservations.markReleased(r.id(), finalStatus);
            recordMovement(after, "RELEASE", r.quantity(), "RESERVATION", r.id().toString(), reason, null);
        }
    }

    /** Thanh toán thành công: hàng giữ → hàng bán. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void commitForOrder(UUID orderId) {
        for (Reservation r : reservations.lockByOrder(orderId, "ACTIVE")) {
            StockLevel after = stocks.commit(r.warehouseId(), r.skuId(), r.quantity())
                    .orElseThrow(() -> new IllegalStateException("Tồn kho lệch khi commit reservation " + r.id()));
            reservations.markCommitted(r.id());
            recordMovement(after, "COMMIT", r.quantity(), "RESERVATION", r.id().toString(), null, null);
        }
    }

    /** Hủy đơn đã thanh toán, chưa giao: trả hàng đã commit về kho. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void returnForOrder(UUID orderId, String reason) {
        for (Reservation r : reservations.lockByOrder(orderId, "COMMITTED")) {
            StockLevel after = stocks.returnStock(r.warehouseId(), r.skuId(), r.quantity())
                    .orElseThrow(() -> new IllegalStateException("Không tìm thấy tồn kho của " + r.skuId()));
            reservations.markReleased(r.id(), "RELEASED");
            recordMovement(after, "RETURN", r.quantity(), "RESERVATION", r.id().toString(), reason, null);
        }
    }

    // ---------------------------------------------------------------- quản lý kho (INVENTORY_STAFF)

    /** Nhập kho (delta > 0) hoặc điều chỉnh (delta có dấu). Lý do bắt buộc (FR-INV-003). */
    @Transactional
    public StockLevel adjust(UUID skuId, int delta, String reason, boolean isImport, UUID actorId) {
        if (delta == 0 || (isImport && delta < 0)) {
            throw new BusinessException(OrderErrorCode.INVALID_STOCK_ADJUSTMENT);
        }
        UUID wh = stocks.defaultWarehouseId();
        StockLevel before = stocks.find(wh, List.of(skuId)).stream().findFirst().orElse(null);
        if (before == null && delta < 0) {
            throw new BusinessException(OrderErrorCode.STOCK_NOT_FOUND);
        }
        StockLevel after = stocks.adjust(wh, skuId, delta)
                .orElseThrow(() -> new BusinessException(OrderErrorCode.INVALID_STOCK_ADJUSTMENT));
        String type = isImport ? "IMPORT" : (delta > 0 ? "ADJUST_IN" : "ADJUST_OUT");
        recordMovement(after, type, Math.abs(delta), "MANUAL", null, reason, actorId);
        audit.log(actorId, "STOCK_" + type, "Stock", skuId,
                before == null ? null : Map.of("onHand", before.onHand(), "reserved", before.reserved()),
                Map.of("onHand", after.onHand(), "reserved", after.reserved(), "reason", reason), null);
        return after;
    }

    @Transactional(readOnly = true)
    public List<StockLevel> levels(List<UUID> skuIds) {
        return stocks.find(stocks.defaultWarehouseId(), skuIds);
    }

    @Transactional(readOnly = true)
    public List<StockLevel> list(int page, int size) {
        return stocks.findAll(stocks.defaultWarehouseId(), size, page * size);
    }

    /** Tái phát trạng thái còn hàng của mọi SKU cho Catalog (FR-CAT-018: tái lập chỉ mục khi lệch). */
    @Transactional
    public int republishAvailability(UUID actorId) {
        List<StockLevel> all = stocks.findAll(stocks.defaultWarehouseId(), Integer.MAX_VALUE, 0);
        all.forEach(availability::publish);
        audit.log(actorId, "AVAILABILITY_REPUBLISHED", "Stock", null, null, Map.of("skus", all.size()), null);
        return all.size();
    }

    // ---------------------------------------------------------------- nội bộ

    /**
     * Ghi ledger + phát inventory.availability-changed khi SKU chuyển giữa còn hàng ↔ hết hàng
     * (chỉ khi đổi trạng thái, không phải mỗi lần giữ kho → không tràn event khi tải cao).
     */
    private void recordMovement(StockLevel after, String type, int qty, String referenceType, String referenceId,
                                String reason, UUID actorId) {
        stocks.recordMovement(after, type, qty, referenceType, referenceId, reason, actorId);
        int before = switch (type) {
            case "RESERVE", "ADJUST_OUT" -> after.available() + qty;
            case "RELEASE", "RETURN", "IMPORT", "ADJUST_IN" -> after.available() - qty;
            default -> after.available(); // COMMIT: on_hand và reserved cùng giảm, available không đổi
        };
        if ((before > 0) != (after.available() > 0)) {
            availability.publish(after);
        }
    }
}
