package com.omni.catalog.service;


import com.omni.catalog.entity.Product;
import com.omni.catalog.entity.ProductStatus;
import com.omni.catalog.entity.Sku;
import com.omni.catalog.repository.ProductRepository;
import com.omni.catalog.repository.SkuRepository;
import com.omni.catalog.exception.CatalogErrorCode;
import com.omni.catalog.repository.BrandRepository;
import com.omni.catalog.repository.CategoryRepository;
import com.omni.catalog.dto.ProductDtos.ProductDetail;
import com.omni.catalog.dto.ProductDtos.ProductRequest;
import com.omni.catalog.dto.ProductDtos.SkuRequest;
import com.omni.catalog.dto.ProductDtos.SkuResponse;
import com.omni.catalog.dto.ProductDtos.SkuUpdateRequest;
import com.omni.catalog.entity.ActiveStatus;
import com.omni.catalog.util.Slugs;
import com.omni.common.api.BusinessException;
import com.omni.common.audit.AuditLogger;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/** Nghiệp vụ quản trị sản phẩm/SKU (CATALOG_STAFF, ADMIN). Mọi thay đổi đều ghi audit (FR-CAT-011). */
@Service
public class ProductAdminService {

    private final ProductRepository products;
    private final SkuRepository skus;
    private final CategoryRepository categories;
    private final BrandRepository brands;
    private final SkuAttributes skuAttributes;
    private final ProductReader reader;
    private final AuditLogger audit;

    public ProductAdminService(ProductRepository products, SkuRepository skus, CategoryRepository categories,
                               BrandRepository brands, SkuAttributes skuAttributes, ProductReader reader,
                               AuditLogger audit) {
        this.products = products;
        this.skus = skus;
        this.categories = categories;
        this.brands = brands;
        this.skuAttributes = skuAttributes;
        this.reader = reader;
        this.audit = audit;
    }

    // ---------------------------------------------------------------- sản phẩm

    @Transactional
    public ProductDetail create(ProductRequest req, UUID actorId) {
        validateRefs(req);
        Product p = new Product();
        apply(p, req);
        if (req.slug() != null) {
            if (products.existsBySlug(req.slug())) {
                throw new BusinessException(CatalogErrorCode.SLUG_ALREADY_EXISTS);
            }
            p.setSlug(req.slug());
        } else {
            p.setSlug(Slugs.unique(Slugs.of(req.name()), products::existsBySlug));
        }
        p.setCreatedBy(actorId);
        p.setUpdatedBy(actorId);
        products.saveAndFlush(p);
        audit.log(actorId, "PRODUCT_CREATED", "Product", p.getId(), null, snapshot(p), null);
        return reader.detail(p);
    }

    @Transactional
    public ProductDetail update(UUID id, ProductRequest req, UUID actorId) {
        validateRefs(req);
        Product p = load(id);
        Map<String, Object> before = snapshot(p);
        apply(p, req);
        if (req.slug() != null && !req.slug().equals(p.getSlug())) {
            if (products.existsBySlugAndIdNot(req.slug(), id)) {
                throw new BusinessException(CatalogErrorCode.SLUG_ALREADY_EXISTS);
            }
            p.setSlug(req.slug());
        }
        p.setUpdatedBy(actorId);
        products.saveAndFlush(p);
        audit.log(actorId, "PRODUCT_UPDATED", "Product", id, before, snapshot(p), null);
        return reader.detail(p);
    }

    /** Xuất bản: cần ít nhất 1 SKU ACTIVE (khách không thể mua sản phẩm không có SKU). */
    @Transactional
    public ProductDetail publish(UUID id, UUID actorId) {
        Product p = load(id);
        if (!skus.existsByProductIdAndStatus(id, ActiveStatus.ACTIVE)) {
            throw new BusinessException(CatalogErrorCode.PRODUCT_NOT_PUBLISHABLE);
        }
        return changeStatus(p, ProductStatus.PUBLISHED, actorId);
    }

    @Transactional
    public ProductDetail archive(UUID id, UUID actorId) {
        return changeStatus(load(id), ProductStatus.ARCHIVED, actorId);
    }

    @Transactional
    public ProductDetail unpublish(UUID id, UUID actorId) {
        return changeStatus(load(id), ProductStatus.DRAFT, actorId);
    }

    @Transactional(readOnly = true)
    public ProductDetail get(UUID id) {
        return reader.detail(load(id));
    }

    // ---------------------------------------------------------------- SKU

    @Transactional
    public SkuResponse addSku(UUID productId, SkuRequest req, UUID actorId) {
        Product p = load(productId);
        String code = req.skuCode().trim().toUpperCase(Locale.ROOT);
        if (skus.existsBySkuCode(code)) {
            throw new BusinessException(CatalogErrorCode.SKU_CODE_ALREADY_EXISTS);
        }
        Sku s = new Sku();
        s.setProductId(p.getId());
        s.setSkuCode(code);
        s.setAttributes(skuAttributes.write(req.attributes()));
        s.setPrice(req.price());
        if (req.maxOrderQty() != null) {
            s.setMaxOrderQty(req.maxOrderQty());
        }
        try {
            skus.saveAndFlush(s);
        } catch (DataIntegrityViolationException e) {
            throw new BusinessException(CatalogErrorCode.SKU_CODE_ALREADY_EXISTS);
        }
        audit.log(actorId, "SKU_CREATED", "Sku", s.getId(), null,
                Map.of("skuCode", code, "productId", productId.toString(), "price", s.getPrice()), null);
        return reader.toSkuResponse(s);
    }

    /** Đổi giá ghi audit riêng PRICE_CHANGED. Giá mới chỉ áp dụng cho đơn tạo SAU thời điểm đổi (đơn cũ có snapshot). */
    @Transactional
    public SkuResponse updateSku(UUID skuId, SkuUpdateRequest req, UUID actorId) {
        Sku s = skus.findById(skuId).orElseThrow(() -> new BusinessException(CatalogErrorCode.SKU_NOT_FOUND));
        long oldPrice = s.getPrice();
        Map<String, Object> before = skuSnapshot(s);
        if (req.attributes() != null) {
            s.setAttributes(skuAttributes.write(req.attributes()));
        }
        if (req.price() != null) {
            s.setPrice(req.price());
        }
        if (req.maxOrderQty() != null) {
            s.setMaxOrderQty(req.maxOrderQty());
        }
        if (req.status() != null) {
            s.setStatus(req.status());
        }
        skus.saveAndFlush(s);
        if (oldPrice != s.getPrice()) {
            audit.log(actorId, "PRICE_CHANGED", "Sku", skuId,
                    Map.of("price", oldPrice), Map.of("price", s.getPrice()), null);
        }
        audit.log(actorId, "SKU_UPDATED", "Sku", skuId, before, skuSnapshot(s), null);
        return reader.toSkuResponse(s);
    }

    // ---------------------------------------------------------------- nội bộ

    private ProductDetail changeStatus(Product p, ProductStatus status, UUID actorId) {
        ProductStatus old = p.getStatus();
        p.setStatus(status);
        if (status == ProductStatus.PUBLISHED && p.getPublishedAt() == null) {
            p.setPublishedAt(Instant.now());
        }
        p.setUpdatedBy(actorId);
        products.saveAndFlush(p);
        audit.log(actorId, "PRODUCT_STATUS_CHANGED", "Product", p.getId(),
                Map.of("status", old), Map.of("status", status), null);
        return reader.detail(p);
    }

    private void validateRefs(ProductRequest req) {
        if (!categories.existsById(req.categoryId())) {
            throw new BusinessException(CatalogErrorCode.CATEGORY_NOT_FOUND);
        }
        if (req.brandId() != null && !brands.existsById(req.brandId())) {
            throw new BusinessException(CatalogErrorCode.BRAND_NOT_FOUND);
        }
    }

    private static void apply(Product p, ProductRequest req) {
        p.setName(req.name().trim());
        p.setDescription(req.description());
        p.setCategoryId(req.categoryId());
        p.setBrandId(req.brandId());
    }

    private Product load(UUID id) {
        return products.findById(id).orElseThrow(() -> new BusinessException(CatalogErrorCode.PRODUCT_NOT_FOUND));
    }

    private static Map<String, Object> snapshot(Product p) {
        Map<String, Object> m = new HashMap<>();
        m.put("name", p.getName());
        m.put("slug", p.getSlug());
        m.put("categoryId", p.getCategoryId());
        m.put("brandId", p.getBrandId());
        m.put("status", p.getStatus());
        return m;
    }

    private static Map<String, Object> skuSnapshot(Sku s) {
        return Map.of("price", s.getPrice(), "status", s.getStatus(), "maxOrderQty", s.getMaxOrderQty(),
                "attributes", s.getAttributes());
    }
}
