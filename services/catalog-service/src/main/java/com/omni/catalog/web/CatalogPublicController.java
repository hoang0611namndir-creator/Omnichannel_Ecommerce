package com.omni.catalog.web;

import com.omni.catalog.brand.BrandService;
import com.omni.catalog.brand.BrandService.BrandResponse;
import com.omni.catalog.category.CategoryService;
import com.omni.catalog.category.CategoryService.CategoryResponse;
import com.omni.catalog.product.ProductDtos.ProductDetail;
import com.omni.catalog.product.ProductDtos.ProductSummary;
import com.omni.catalog.product.ProductDtos.SkuInfo;
import com.omni.catalog.product.ProductReader;
import com.omni.catalog.product.ProductSearchRepository;
import com.omni.catalog.product.ProductSearchRepository.Criteria;
import com.omni.catalog.product.ProductSearchRepository.Sort;
import com.omni.catalog.product.ProductStatus;
import com.omni.common.api.PageResponse;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

/** API công khai (khách vãng lai xem được): GET /api/v1/catalog/** */
@RestController
@RequestMapping("/api/v1/catalog")
public class CatalogPublicController {

    private final CategoryService categoryService;
    private final BrandService brandService;
    private final ProductSearchRepository search;
    private final ProductReader reader;

    public CatalogPublicController(CategoryService categoryService, BrandService brandService,
                                   ProductSearchRepository search, ProductReader reader) {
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

    /** Tìm kiếm + lọc + sắp xếp. sort: RELEVANCE | NEWEST | PRICE_ASC | PRICE_DESC | NAME */
    @GetMapping("/products")
    public PageResponse<ProductSummary> products(
            @RequestParam(required = false) @Size(max = 100) String q,
            @RequestParam(required = false) UUID categoryId,
            @RequestParam(required = false) UUID brandId,
            @RequestParam(required = false) @Min(0) Long minPrice,
            @RequestParam(required = false) @Min(0) Long maxPrice,
            @RequestParam(required = false) Sort sort,
            @RequestParam(defaultValue = "0") @Min(0) @Max(10_000) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return search.search(new Criteria(q, categoryId, brandId, minPrice, maxPrice,
                ProductStatus.PUBLISHED, true, sort, page, size));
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
