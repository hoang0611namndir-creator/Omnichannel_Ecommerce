package com.omni.catalog.service;


import com.omni.catalog.entity.Product;
import com.omni.catalog.entity.ProductStatus;
import com.omni.catalog.entity.Sku;
import com.omni.catalog.repository.ProductRepository;
import com.omni.catalog.repository.SkuRepository;
import com.omni.catalog.exception.CatalogErrorCode;
import com.omni.catalog.repository.BrandRepository;
import com.omni.catalog.repository.CategoryRepository;
import com.omni.catalog.entity.ProductImage;
import com.omni.catalog.repository.ProductImageRepository;
import com.omni.catalog.dto.ProductDtos.ImageResponse;
import com.omni.catalog.dto.ProductDtos.ProductDetail;
import com.omni.catalog.dto.ProductDtos.Ref;
import com.omni.catalog.dto.ProductDtos.SkuInfo;
import com.omni.catalog.dto.ProductDtos.SkuResponse;
import com.omni.catalog.entity.ActiveStatus;
import com.omni.common.api.BusinessException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/** Dựng response chi tiết sản phẩm / SKU (dùng chung cho API công khai và quản trị). */
@Component
public class ProductReader {

    private final ProductRepository products;
    private final SkuRepository skus;
    private final CategoryRepository categories;
    private final BrandRepository brands;
    private final ProductImageRepository images;
    private final SkuAttributes skuAttributes;

    public ProductReader(ProductRepository products, SkuRepository skus, CategoryRepository categories,
                         BrandRepository brands, ProductImageRepository images, SkuAttributes skuAttributes) {
        this.products = products;
        this.skus = skus;
        this.categories = categories;
        this.brands = brands;
        this.images = images;
        this.skuAttributes = skuAttributes;
    }

    /** Chi tiết cho khách: chỉ sản phẩm PUBLISHED, chỉ SKU ACTIVE. Tra theo id hoặc slug. */
    @Transactional(readOnly = true)
    public ProductDetail publicDetail(String idOrSlug) {
        Optional<Product> found = parseUuid(idOrSlug).flatMap(products::findById)
                .or(() -> products.findBySlug(idOrSlug));
        Product p = found.filter(x -> x.getStatus() == ProductStatus.PUBLISHED)
                .orElseThrow(() -> new BusinessException(CatalogErrorCode.PRODUCT_NOT_FOUND));
        return build(p, true);
    }

    /** Chi tiết đầy đủ cho quản trị (mọi trạng thái). */
    public ProductDetail detail(Product p) {
        return build(p, false);
    }

    public SkuResponse toSkuResponse(Sku s) {
        return new SkuResponse(s.getId(), s.getSkuCode(), skuAttributes.read(s.getAttributes()), s.getPrice(),
                s.getCurrency(), s.getStatus(), s.getMaxOrderQty(), s.isInStock());
    }

    /**
     * Tra nhiều SKU một lần cho Order service. SKU không tồn tại thì không có trong kết quả —
     * Order tự so sánh để báo lỗi.
     */
    @Transactional(readOnly = true)
    public List<SkuInfo> skuInfos(Collection<UUID> skuIds) {
        List<Sku> found = skus.findByIdIn(skuIds);
        Map<UUID, Product> productById = products.findAllById(found.stream().map(Sku::getProductId).toList())
                .stream().collect(Collectors.toMap(Product::getId, Function.identity()));
        Map<UUID, String> imageByProduct = new HashMap<>();
        for (UUID productId : productById.keySet()) {
            imageByProduct.put(productId, primaryImageUrl(images.findByProductIdOrderBySortOrderAscCreatedAtAsc(productId)));
        }
        return found.stream().map(s -> {
            Product p = productById.get(s.getProductId());
            boolean sellable = s.getStatus() == ActiveStatus.ACTIVE && p.getStatus() == ProductStatus.PUBLISHED;
            return new SkuInfo(s.getId(), s.getSkuCode(), p.getId(), p.getName(), skuAttributes.read(s.getAttributes()),
                    s.getPrice(), s.getCurrency(), s.getMaxOrderQty(), sellable, imageByProduct.get(p.getId()));
        }).toList();
    }

    private ProductDetail build(Product p, boolean publicView) {
        List<Sku> productSkus = skus.findByProductIdOrderByPriceAscSkuCodeAsc(p.getId()).stream()
                .filter(s -> !publicView || s.getStatus() == ActiveStatus.ACTIVE)
                .toList();
        List<ImageResponse> productImages = images.findByProductIdOrderBySortOrderAscCreatedAtAsc(p.getId()).stream()
                .map(ProductReader::toImageResponse).toList();
        Ref category = categories.findById(p.getCategoryId())
                .map(c -> new Ref(c.getId(), c.getName(), c.getSlug())).orElse(null);
        Ref brand = p.getBrandId() == null ? null : brands.findById(p.getBrandId())
                .map(b -> new Ref(b.getId(), b.getName(), b.getSlug())).orElse(null);
        Long min = productSkus.stream().map(Sku::getPrice).min(Long::compare).orElse(null);
        Long max = productSkus.stream().map(Sku::getPrice).max(Long::compare).orElse(null);
        return new ProductDetail(p.getId(), p.getName(), p.getSlug(), p.getDescription(), p.getStatus(),
                category, brand, min, max, productSkus.stream().map(this::toSkuResponse).toList(),
                productImages, p.getPublishedAt(), p.getUpdatedAt());
    }

    public static ImageResponse toImageResponse(ProductImage i) {
        return new ImageResponse(i.getId(), i.getSkuId(), i.getUrl(), i.getMimeType(), i.getWidth(), i.getHeight(),
                i.isPrimary(), i.getSortOrder());
    }

    private static String primaryImageUrl(List<ProductImage> list) {
        return list.stream().filter(ProductImage::isPrimary).findFirst()
                .or(() -> list.stream().findFirst())
                .map(ProductImage::getUrl).orElse(null);
    }

    private static Optional<UUID> parseUuid(String value) {
        try {
            return Optional.of(UUID.fromString(value));
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }
}
