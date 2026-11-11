package com.omni.catalog.controller;

import com.omni.catalog.service.BrandService;
import com.omni.catalog.service.BrandService.BrandResponse;
import com.omni.catalog.service.CategoryService;
import com.omni.catalog.service.CategoryService.CategoryResponse;
import com.omni.catalog.dto.ProductDtos.ProductDetail;
import com.omni.catalog.dto.ProductDtos.ProductSummary;
import com.omni.catalog.dto.ProductDtos.SkuInfo;
import com.omni.catalog.service.ProductReader;
import com.omni.catalog.repository.ProductSearchRepository;
import com.omni.catalog.repository.ProductSearchRepository.Criteria;
import com.omni.catalog.repository.ProductSearchRepository.Sort;
import com.omni.catalog.entity.ProductStatus;
import com.omni.common.api.PageResponse;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.omni.common.api.BusinessException;
import com.omni.common.api.CommonErrorCode;
import tools.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Pattern;
import java.util.UUID;

/** API công khai (khách vãng lai xem được): GET /api/v1/catalog/** */
@RestController
@RequestMapping("/api/v1/catalog")
public class CatalogPublicController {

    private final CategoryService categoryService;
    private final BrandService brandService;
    private final ProductSearchRepository search;
    private static final String ATTR_PREFIX = "attr.";
    private static final Pattern ATTR_NAME = Pattern.compile("[A-Za-z0-9_]{1,30}");

    private final ProductReader reader;
    private final ObjectMapper objectMapper;

    public CatalogPublicController(CategoryService categoryService, BrandService brandService,
                                   ProductSearchRepository search, ProductReader reader, ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
        this.categoryService = categoryService;
        this.brandService = brandService;
        this.search = search;
        this.reader = reader;
    }

    @GetMapping("/categories")
    public List<CategoryResponse> categories() {
        return categoryService.activeTree();
    }

    @GetMapping("/brands")
    public List<BrandResponse> brands() {
        return brandService.listActive();
    }

    /**
     * Tìm kiếm + lọc + sắp xếp. sort: RELEVANCE | NEWEST | PRICE_ASC | PRICE_DESC | NAME.
     * q khớp tên, mô tả, mã SKU, tên thương hiệu, tên danh mục. inStock=true: chỉ sản phẩm còn hàng.
     * Lọc thuộc tính biến thể: thêm tham số dạng attr.&lt;tên&gt;=&lt;giá trị&gt;, vd. ?attr.color=Đen&amp;attr.size=M
     * (tối đa 5 thuộc tính; phải có 1 SKU khớp tất cả).
     */
    @GetMapping("/products")
    public PageResponse<ProductSummary> products(
            @RequestParam(required = false) @Size(max = 100) String q,
            @RequestParam(required = false) UUID categoryId,
            @RequestParam(required = false) UUID brandId,
            @RequestParam(required = false) @Min(0) Long minPrice,
            @RequestParam(required = false) @Min(0) Long maxPrice,
            @RequestParam(required = false) Boolean inStock,
            @RequestParam(required = false) Sort sort,
            @RequestParam(defaultValue = "0") @Min(0) @Max(10_000) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size,
            @RequestParam Map<String, String> allParams) {
        return search.search(new Criteria(q, categoryId, brandId, minPrice, maxPrice,
                ProductStatus.PUBLISHED, true, inStock, attributeFilter(allParams), sort, page, size));
    }

    /** attr.color=Đen&attr.size=M → {"color":"Đen","size":"M"} (JSON để so khớp jsonb @>). */
    private String attributeFilter(Map<String, String> params) {
        Map<String, String> attrs = new TreeMap<>();
        params.forEach((k, v) -> {
            if (k.startsWith(ATTR_PREFIX) && v != null && !v.isBlank()) {
                String name = k.substring(ATTR_PREFIX.length());
                if (!ATTR_NAME.matcher(name).matches() || v.length() > 50) {
                    throw new BusinessException(CommonErrorCode.VALIDATION_ERROR, "Bộ lọc thuộc tính không hợp lệ",
                            Map.of("param", k));
                }
                attrs.put(name, v.trim());
            }
        });
        if (attrs.size() > 5) {
            throw new BusinessException(CommonErrorCode.VALIDATION_ERROR, "Tối đa 5 bộ lọc thuộc tính");
        }
        return attrs.isEmpty() ? null : objectMapper.writeValueAsString(attrs);
    }

    @GetMapping("/products/{idOrSlug}")
    public ProductDetail product(@PathVariable String idOrSlug) {
        return reader.publicDetail(idOrSlug);
    }

    /**
     * Tra nhiều SKU một lần: GET /api/v1/catalog/skus?ids=a,b,c — Order service dùng để lấy giá/trạng thái
     * khi thêm giỏ hàng và tạo đơn (snapshot). Trả cả SKU không bán được (sellable=false) để Order báo lỗi rõ.
     */
    @GetMapping("/skus")
    public List<SkuInfo> skus(@RequestParam @Size(min = 1, max = 100) List<UUID> ids) {
        return reader.skuInfos(ids);
    }
}
