package com.omni.order.controller;


import com.omni.order.service.InventoryService;
import com.omni.common.api.PageResponse;
import com.omni.order.repository.InventoryQueryRepository;
import com.omni.order.repository.InventoryQueryRepository.MovementView;
import com.omni.order.repository.InventoryQueryRepository.ReservationView;
import jakarta.validation.constraints.Pattern;
import java.util.Map;
import com.omni.common.security.AuthUser;
import com.omni.order.repository.StockRepository.StockLevel;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/inventory")
public class InventoryController {

    private final InventoryService inventory;
    private final InventoryQueryRepository query;

    public InventoryController(InventoryService inventory, InventoryQueryRepository query) {
        this.query = query;
        this.inventory = inventory;
    }

    public record AvailabilityResponse(UUID skuId, int available) {
    }

    public record AdjustRequest(@NotNull Integer quantity, @NotBlank @Size(max = 255) String reason) {
    }

    /** Công khai: số lượng còn bán được (để FE hiện "còn hàng"/"hết hàng"). Không lộ on_hand/reserved. */
    @GetMapping("/availability")
    public List<AvailabilityResponse> availability(@RequestParam @Size(min = 1, max = 100) List<UUID> skuIds) {
        return inventory.levels(skuIds).stream()
                .map(s -> new AvailabilityResponse(s.skuId(), Math.max(0, s.available()))).toList();
    }

    // ---------------------------------------------------------------- INVENTORY_STAFF, ADMIN

    @GetMapping("/stocks")
    public List<StockLevel> stocks(@RequestParam(required = false) List<UUID> skuIds,
                                   @RequestParam(defaultValue = "0") @Min(0) int page,
                                   @RequestParam(defaultValue = "50") @Min(1) @Max(200) int size) {
        return skuIds == null || skuIds.isEmpty() ? inventory.list(page, size) : inventory.levels(skuIds);
    }

    /** Reservation theo SKU / đơn / trạng thái (ACTIVE, COMMITTED, RELEASED, EXPIRED). */
    @GetMapping("/reservations")
    public PageResponse<ReservationView> reservations(@RequestParam(required = false) UUID skuId,
                                                      @RequestParam(required = false) UUID orderId,
                                                      @RequestParam(required = false)
                                                      @Pattern(regexp = "ACTIVE|COMMITTED|RELEASED|EXPIRED") String status,
                                                      @RequestParam(defaultValue = "0") @Min(0) int page,
                                                      @RequestParam(defaultValue = "50") @Min(1) @Max(200) int size) {
        return query.reservations(skuId, orderId, status, page, size);
    }

    /** Ledger biến động tồn (FR-INV-004) — bất biến, mới nhất trước. */
    @GetMapping("/movements")
    public PageResponse<MovementView> movements(@RequestParam(required = false) UUID skuId,
                                                @RequestParam(required = false)
                                                @Pattern(regexp = "IMPORT|ADJUST_IN|ADJUST_OUT|RESERVE|RELEASE|COMMIT|RETURN")
                                                String type,
                                                @RequestParam(defaultValue = "0") @Min(0) int page,
                                                @RequestParam(defaultValue = "50") @Min(1) @Max(200) int size) {
        return query.movements(skuId, type, page, size);
    }

    /** Phát lại trạng thái còn hàng của mọi SKU cho Catalog (khi bộ lọc "còn hàng" bị lệch). */
    @PostMapping("/availability/republish")
    public Map<String, Integer> republishAvailability() {
        return Map.of("skus", inventory.republishAvailability(AuthUser.current().id()));
    }

    /** Nhập kho: quantity > 0. */
    @PostMapping("/stocks/{skuId}/import")
    public StockLevel importStock(@PathVariable UUID skuId, @Valid @RequestBody AdjustRequest req) {
        return inventory.adjust(skuId, req.quantity(), req.reason(), true, AuthUser.current().id());
    }

    /** Điều chỉnh (kiểm kê, hư hỏng...): quantity có dấu, không được làm on_hand < reserved. */
    @PostMapping("/stocks/{skuId}/adjust")
    public StockLevel adjust(@PathVariable UUID skuId, @Valid @RequestBody AdjustRequest req) {
        return inventory.adjust(skuId, req.quantity(), req.reason(), false, AuthUser.current().id());
    }
}
