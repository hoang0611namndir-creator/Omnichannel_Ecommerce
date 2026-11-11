package com.omni.order.controller;


import com.omni.order.entity.Order;
import com.omni.order.entity.OrderStatus;
import com.omni.order.service.OrderLifecycleService;
import com.omni.order.service.OrderQueryService;
import com.omni.order.service.PlaceOrderService;
import com.omni.common.api.PageResponse;
import com.omni.common.security.AuthUser;
import com.omni.common.security.Roles;
import com.omni.order.dto.OrderDtos.CancelRequest;
import com.omni.order.dto.OrderDtos.OrderDetail;
import com.omni.order.dto.OrderDtos.OrderSummary;
import com.omni.order.dto.OrderDtos.PlaceOrderRequest;
import com.omni.order.dto.OrderDtos.PlaceOrderResult;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.omni.order.service.OrderQueryService.SearchCriteria;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/orders")
public class OrderController {

    private final PlaceOrderService placeOrder;
    private final OrderQueryService query;
    private final OrderLifecycleService lifecycle;

    public OrderController(PlaceOrderService placeOrder, OrderQueryService query, OrderLifecycleService lifecycle) {
        this.placeOrder = placeOrder;
        this.query = query;
        this.lifecycle = lifecycle;
    }

    /**
     * Đặt hàng. Bắt buộc header Idempotency-Key (FE sinh UUID mỗi lần bấm "Đặt hàng", gửi lại khi retry).
     * 201 = đơn mới; 200 + header Idempotent-Replayed: true = trả lại đơn đã tạo trước đó với cùng key.
     */
    @PostMapping
    public ResponseEntity<OrderDetail> place(@RequestHeader(value = "Idempotency-Key", required = false) String key,
                                             @Valid @RequestBody PlaceOrderRequest req) {
        AuthUser user = AuthUser.current();
        PlaceOrderResult result = placeOrder.place(user.id(), user.email(), key, req);
        return ResponseEntity.status(result.replayed() ? HttpStatus.OK : HttpStatus.CREATED)
                .header("Idempotent-Replayed", String.valueOf(result.replayed()))
                .body(result.order());
    }

    @GetMapping
    public PageResponse<OrderSummary> mine(@RequestParam(defaultValue = "0") @Min(0) int page,
                                           @RequestParam(defaultValue = "10") @Min(1) @Max(50) int size) {
        return query.mine(AuthUser.current().id(), page, size);
    }

    /** Khách chỉ xem được đơn của mình; ORDER_STAFF/ADMIN xem mọi đơn. */
    @GetMapping("/{id}")
    public OrderDetail get(@PathVariable UUID id) {
        AuthUser user = AuthUser.current();
        return query.detail(id, isStaff(user) ? null : user.id());
    }

    @PostMapping("/{id}/cancel")
    public OrderDetail cancel(@PathVariable UUID id, @Valid @RequestBody(required = false) CancelRequest req) {
        AuthUser user = AuthUser.current();
        String reason = req == null ? null : req.reason();
        Order o = isStaff(user) && !query.isOwner(id, user.id())
                ? lifecycle.cancelByStaff(id, user.id(), reason)
                : lifecycle.cancelByCustomer(id, user.id(), reason);
        return query.toDetail(o);
    }

    // ---------------------------------------------------------------- ORDER_STAFF, ADMIN

    /**
     * Tìm/lọc đơn (FR-ORD-013): ?status=&code=ORD-2026&customerId=&email=&from=2026-11-01T00:00:00Z&to=...
     * from/to theo ISO-8601 (UTC), lọc theo thời điểm tạo đơn [from, to).
     */
    @GetMapping("/manage")
    public PageResponse<OrderSummary> all(@RequestParam(required = false) OrderStatus status,
                                          @RequestParam(required = false) @Size(max = 30) String code,
                                          @RequestParam(required = false) UUID customerId,
                                          @RequestParam(required = false) @Size(max = 255) String email,
                                          @RequestParam(required = false) Instant from,
                                          @RequestParam(required = false) Instant to,
                                          @RequestParam(defaultValue = "0") @Min(0) int page,
                                          @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return query.search(new SearchCriteria(status, code, customerId, email, from, to), page, size);
    }

    @PostMapping("/{id}/ship")
    public OrderDetail ship(@PathVariable UUID id) {
        return query.toDetail(lifecycle.ship(id, AuthUser.current().id()));
    }

    @PostMapping("/{id}/complete")
    public OrderDetail complete(@PathVariable UUID id) {
        return query.toDetail(lifecycle.complete(id, AuthUser.current().id()));
    }

    private static boolean isStaff(AuthUser user) {
        return user.hasRole(Roles.ORDER_STAFF) || user.hasRole(Roles.ADMIN);
    }
}
