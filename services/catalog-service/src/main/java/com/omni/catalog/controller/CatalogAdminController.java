package com.omni.catalog.controller;

import com.omni.catalog.service.BrandService;
import com.omni.catalog.service.BrandService.BrandRequest;
import com.omni.catalog.service.BrandService.BrandResponse;
import com.omni.catalog.service.CategoryService;
import com.omni.catalog.service.CategoryService.CategoryRequest;
import com.omni.catalog.service.CategoryService.CategoryResponse;
import com.omni.catalog.service.ImageService;
import com.omni.catalog.service.ProductAdminService;
import com.omni.catalog.dto.ProductDtos.ImageResponse;
import com.omni.catalog.dto.ProductDtos.ProductDetail;
import com.omni.catalog.dto.ProductDtos.ProductRequest;
import com.omni.catalog.dto.ProductDtos.ProductSummary;
import com.omni.catalog.dto.ProductDtos.SkuRequest;
import com.omni.catalog.dto.ProductDtos.SkuResponse;
import com.omni.catalog.dto.ProductDtos.SkuUpdateRequest;
import com.omni.catalog.repository.ProductSearchRepository;
import com.omni.catalog.repository.ProductSearchRepository.Criteria;
import com.omni.catalog.repository.ProductSearchRepository.Sort;
import com.omni.catalog.entity.ProductStatus;
import com.omni.common.api.PageResponse;
import com.omni.common.security.AuthUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;
import java.util.UUID;

/** Quản trị catalog: /api/v1/catalog/admin/** — chỉ CATALOG_STAFF, ADMIN (xem SecurityConfig). */
@RestController
@RequestMapping("/api/v1/catalog/admin")
public class CatalogAdminController {

    private final CategoryService categoryService;
    private final BrandService brandService;
    private final ProductAdminService productService;
    private final ProductSearchRepository search;
    private final ImageService imageService;

    public CatalogAdminController(CategoryService categoryService, BrandService brandService,
                                  ProductAdminService productService, ProductSearchRepository search,
                                  ImageService imageService) {
        this.categoryService = categoryService;
        this.brandService = brandService;
        this.productService = productService;
        this.search = search;
        this.imageService = imageService;
    }

    private static UUID actor() {
        return AuthUser.current().id();
    }

    // ---------------------------------------------------------------- danh mục

    @GetMapping("/categories")
    public List<CategoryResponse> categories() {
        return categoryService.fullTree();
    }

    @PostMapping("/categories")
    @ResponseStatus(HttpStatus.CREATED)
    public CategoryResponse createCategory(@Valid @RequestBody CategoryRequest req) {
        return categoryService.create(req, actor());
    }

    @PutMapping("/categories/{id}")
    public CategoryResponse updateCategory(@PathVariable UUID id, @Valid @RequestBody CategoryRequest req) {
        return categoryService.update(id, req, actor());
    }

    // ---------------------------------------------------------------- thương hiệu

    @GetMapping("/brands")
    public List<BrandResponse> brands() {
        return brandService.listAll();
    }

    @PostMapping("/brands")
    @ResponseStatus(HttpStatus.CREATED)
    public BrandResponse createBrand(@Valid @RequestBody BrandRequest req) {
        return brandService.create(req, actor());
    }

    @PutMapping("/brands/{id}")
    public BrandResponse updateBrand(@PathVariable UUID id, @Valid @RequestBody BrandRequest req) {
        return brandService.update(id, req, actor());
    }

    // ---------------------------------------------------------------- sản phẩm

    @GetMapping("/products")
    public PageResponse<ProductSummary> products(
            @RequestParam(required = false) String q,
            @RequestParam(required = false) ProductStatus status,
            @RequestParam(required = false) UUID categoryId,
            @RequestParam(required = false) UUID brandId,
            @RequestParam(required = false) Sort sort,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return search.search(new Criteria(q, categoryId, brandId, null, null, status, false, null, null, sort, page, size));
    }

    @GetMapping("/products/{id}")
    public ProductDetail product(@PathVariable UUID id) {
        return productService.get(id);
    }

    @PostMapping("/products")
    @ResponseStatus(HttpStatus.CREATED)
    public ProductDetail createProduct(@Valid @RequestBody ProductRequest req) {
        return productService.create(req, actor());
    }

    @PutMapping("/products/{id}")
    public ProductDetail updateProduct(@PathVariable UUID id, @Valid @RequestBody ProductRequest req) {
        return productService.update(id, req, actor());
    }

    @PostMapping("/products/{id}/publish")
    public ProductDetail publish(@PathVariable UUID id) {
        return productService.publish(id, actor());
    }

    @PostMapping("/products/{id}/unpublish")
    public ProductDetail unpublish(@PathVariable UUID id) {
        return productService.unpublish(id, actor());
    }

    @PostMapping("/products/{id}/archive")
    public ProductDetail archive(@PathVariable UUID id) {
        return productService.archive(id, actor());
    }

    // ---------------------------------------------------------------- SKU

    @PostMapping("/products/{id}/skus")
    @ResponseStatus(HttpStatus.CREATED)
    public SkuResponse addSku(@PathVariable UUID id, @Valid @RequestBody SkuRequest req) {
        return productService.addSku(id, req, actor());
    }

    @PatchMapping("/skus/{skuId}")
    public SkuResponse updateSku(@PathVariable UUID skuId, @Valid @RequestBody SkuUpdateRequest req) {
        return productService.updateSku(skuId, req, actor());
    }

    // ---------------------------------------------------------------- ảnh

    /** multipart/form-data: file (bắt buộc), skuId, primary. */
    @PostMapping(value = "/products/{id}/images", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    public ImageResponse uploadImage(@PathVariable UUID id,
                                     @RequestPart("file") MultipartFile file,
                                     @RequestParam(required = false) UUID skuId,
                                     @RequestParam(defaultValue = "false") boolean primary) {
        return imageService.upload(id, file, skuId, primary, actor());
    }

    @PostMapping("/images/{imageId}/primary")
    public ImageResponse setPrimary(@PathVariable UUID imageId) {
        return imageService.setPrimary(imageId, actor());
    }

    @DeleteMapping("/images/{imageId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteImage(@PathVariable UUID imageId) {
        imageService.delete(imageId, actor());
    }
}
