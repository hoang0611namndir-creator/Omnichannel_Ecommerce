package com.omni.order.inventory;

import com.omni.common.api.BusinessException;
import com.omni.common.audit.AuditLogger;
import com.omni.order.OrderErrorCode;
import com.omni.order.inventory.ReservationRepository.Reservation;
import com.omni.order.inventory.StockRepository.StockLevel;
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

    public InventoryService(StockRepository stocks, ReservationRepository reservations, AuditLogger audit) {
        this.stocks = stocks;
        this.reservations = reservations;
        this.audit = audit;
    }

    /**
     * Giữ kho cho cả đơn. Khóa dòng stocks theo thứ tự sku_id tăng dần → 2 đơn cùng nhiều SKU
     * không thể khóa chéo nhau (deadlock). Thiếu 1 SKU → ném OUT_OF_STOCK → rollback toàn bộ đơn.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void reserveForOrder(UUID orderId, List<Line> lines, Instant expiresAt) {
        UUID wh = stocks.defaultWarehouseId();
        for (Line line : lines.stream().sorted(Comparator.comparing(Line::skuId)).toList()) {
            StockLevel after = stocks.reserve(wh, line.skuId(), line.quantity())
                    .orElseThrow(() -> new BusinessException(OrderErrorCode.OUT_OF_STOCK, null,
                            Map.of("skuId", line.skuId(), "requested", line.quantity())));
            UUID reservationId = reservations.insert(orderId, wh, line.skuId(), line.quantity(), expiresAt);
            stocks.recordMovement(after, "RESERVE", line.quantity(), "RESERVATION", reservationId.toString(),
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
            stocks.recordMovement(after, "RELEASE", r.quantity(), "RESERVATION", r.id().toString(), reason, null);
        }
    }

    /** Thanh toán thành công: hàng giữ → hàng bán. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void commitForOrder(UUID orderId) {
        for (Reservation r : reservations.lockByOrder(orderId, "ACTIVE")) {
            StockLevel after = stocks.commit(r.warehouseId(), r.skuId(), r.quantity())
                    .orElseThrow(() -> new IllegalStateException("Tồn kho lệch khi commit reservation " + r.id()));
            reservations.markCommitted(r.id());
            stocks.recordMovement(after, "COMMIT", r.quantity(), "RESERVATION", r.id().toString(), null, null);
        }
    }

    /** Hủy đơn đã thanh toán, chưa giao: trả hàng đã commit về kho. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void returnForOrder(UUID orderId, String reason) {
        for (Reservation r : reservations.lockByOrder(orderId, "COMMITTED")) {
            StockLevel after = stocks.returnStock(r.warehouseId(), r.skuId(), r.quantity())
                    .orElseThrow(() -> new IllegalStateException("Không tìm thấy tồn kho của " + r.skuId()));
            reservations.markReleased(r.id(), "RELEASED");
            stocks.recordMovement(after, "RETURN", r.quantity(), "RESERVATION", r.id().toString(), reason, null);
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
        stocks.recordMovement(after, type, Math.abs(delta), "MANUAL", null, reason, actorId);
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
}
