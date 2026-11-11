package com.omni.catalog.dto;


import com.omni.catalog.entity.ProductStatus;
import com.omni.catalog.entity.ActiveStatus;
import com.omni.catalog.util.Slugs;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class ProductDtos {

    private ProductDtos() {
    }

    // ---------------------------------------------------------------- request (quản trị)

    public record ProductRequest(
            @NotBlank @Size(max = 255) String name,
            @Size(max = 280) @Pattern(regexp = Slugs.PATTERN, message = "slug chỉ gồm a-z, 0-9 và dấu -") String slug,
            @Size(max = 20000) String description,
            @NotNull UUID categoryId,
            UUID brandId) {
    }

    public record SkuRequest(
            @NotBlank @Size(max = 64) @Pattern(regexp = "^[A-Za-z0-9._-]+$", message = "mã SKU chỉ gồm chữ, số và . _ -")
            String skuCode,
            Map<@Size(max = 50) String, @Size(max = 100) String> attributes,
            @NotNull @PositiveOrZero @Max(1_000_000_000_000L) Long price,
            @Min(1) @Max(1000) Integer maxOrderQty) {
    }

    /** Chỉ cập nhật field khác null. Mã SKU không đổi được (đơn cũ đã lưu snapshot theo mã). */
    public record SkuUpdateRequest(
            Map<@Size(max = 50) String, @Size(max = 100) String> attributes,
            @PositiveOrZero @Max(1_000_000_000_000L) Long price,
            @Min(1) @Max(1000) Integer maxOrderQty,
            ActiveStatus status) {
    }

    // ---------------------------------------------------------------- response

    public record Ref(UUID id, String name, String slug) {
    }

    public record SkuResponse(UUID id, String skuCode, Map<String, Object> attributes, long price, String currency,
                              ActiveStatus status, int maxOrderQty, boolean inStock) {
    }

    public record ImageResponse(UUID id, UUID skuId, String url, String mimeType, Integer width, Integer height,
                                boolean primary, int sortOrder) {
    }

    public record ProductDetail(UUID id, String name, String slug, String description, ProductStatus status,
                                Ref category, Ref brand, Long minPrice, Long maxPrice,
                                List<SkuResponse> skus, List<ImageResponse> images,
                                Instant publishedAt, Instant updatedAt) {
    }

    /** Một dòng trong danh sách / kết quả tìm kiếm. */
    public record ProductSummary(UUID id, String name, String slug, ProductStatus status, UUID categoryId,
                                 UUID brandId, Long minPrice, Long maxPrice, String imageUrl, boolean inStock) {
    }

    /**
     * Thông tin SKU cho Order service (giỏ hàng, tạo đơn — lưu snapshot).
     * {@code sellable} = SKU ACTIVE và sản phẩm PUBLISHED.
     */
    public record SkuInfo(UUID skuId, String skuCode, UUID productId, String productName,
                          Map<String, Object> attributes, long price, String currency, int maxOrderQty,
                          boolean sellable, String imageUrl) {
    }
}
