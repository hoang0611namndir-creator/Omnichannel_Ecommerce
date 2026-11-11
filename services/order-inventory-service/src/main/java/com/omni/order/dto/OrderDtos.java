package com.omni.order.dto;


import com.omni.order.entity.Order;
import com.omni.order.entity.OrderStatus;
import com.omni.order.repository.OrderHistoryRepository.HistoryEntry;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class OrderDtos {

    private OrderDtos() {
    }

    // ---------------------------------------------------------------- request

    public record ItemRequest(@NotNull UUID skuId, @NotNull @Min(1) @Max(1000) Integer quantity) {
    }

    /** Địa chỉ giao hàng: FE lấy từ sổ địa chỉ (Identity) rồi gửi kèm → Order lưu snapshot, không gọi Identity. */
    public record ShippingAddress(
            @NotBlank @Size(max = 150) String recipientName,
            @NotBlank @Pattern(regexp = "^(0|\\+84)\\d{9,10}$", message = "Số điện thoại không hợp lệ") String phone,
            @NotBlank @Size(max = 255) String addressLine,
            @NotBlank @Size(max = 100) String ward,
            @NotBlank @Size(max = 100) String district,
            @NotBlank @Size(max = 100) String province) {
    }

    /**
     * items = null → đặt toàn bộ giỏ hàng (xong thì xóa các dòng đó khỏi giỏ).
     * items có giá trị → "mua ngay" (không đụng giỏ) — tiện cho k6/test.
     */
    public record PlaceOrderRequest(
            @Size(min = 1, max = 50) List<@Valid ItemRequest> items,
            @NotNull @Valid ShippingAddress shippingAddress,
            @Size(max = 500) String note) {
    }

    public record CancelRequest(@Size(max = 500) String reason) {
    }

    // ---------------------------------------------------------------- response

    public record ItemResponse(UUID skuId, String skuCode, UUID productId, String productName,
                               Map<String, Object> attributes, String imageUrl, long unitPrice, int quantity,
                               long lineTotal) {
    }

    public record OrderDetail(UUID id, String orderCode, OrderStatus status, String paymentStatus,
                              long subtotal, long discountTotal, long taxTotal, long shippingFee, long grandTotal,
                              String currency, ShippingAddress shippingAddress, String contactEmail, String note,
                              List<ItemResponse> items, Instant reservationExpiresAt, Instant createdAt,
                              Instant confirmedAt, Instant cancelledAt, String cancelReason,
                              List<HistoryEntry> history) {
    }

    public record OrderSummary(UUID id, String orderCode, OrderStatus status, String paymentStatus, long grandTotal,
                               String currency, int itemCount, String firstItemName, String imageUrl,
                               Instant createdAt) {
    }

    /** Kết quả đặt hàng: replayed = true khi trả lại đơn cũ do gửi lại cùng Idempotency-Key. */
    public record PlaceOrderResult(OrderDetail order, boolean replayed) {
    }
}
