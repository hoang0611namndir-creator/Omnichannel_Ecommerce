package com.omni.catalog.service;


import com.omni.catalog.entity.Brand;
import com.omni.catalog.repository.BrandRepository;
import com.omni.catalog.exception.CatalogErrorCode;
import com.omni.catalog.entity.ActiveStatus;
import com.omni.catalog.util.Slugs;
import com.omni.common.api.BusinessException;
import com.omni.common.audit.AuditLogger;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
public class BrandService {

    private final BrandRepository brands;
    private final AuditLogger audit;

    public BrandService(BrandRepository brands, AuditLogger audit) {
        this.brands = brands;
        this.audit = audit;
    }

    public record BrandRequest(
            @NotBlank @Size(max = 150) String name,
            @Size(max = 160) @Pattern(regexp = Slugs.PATTERN, message = "slug chỉ gồm a-z, 0-9 và dấu -") String slug,
            @Size(max = 500) String logoUrl,
            ActiveStatus status) {
    }

    public record BrandResponse(UUID id, String name, String slug, String logoUrl, ActiveStatus status) {
        static BrandResponse of(Brand b) {
            return new BrandResponse(b.getId(), b.getName(), b.getSlug(), b.getLogoUrl(), b.getStatus());
        }
    }

    @Transactional(readOnly = true)
    public List<BrandResponse> listActive() {
        return brands.findByStatusOrderByNameAsc(ActiveStatus.ACTIVE).stream().map(BrandResponse::of).toList();
    }

    @Transactional(readOnly = true)
    public List<BrandResponse> listAll() {
        return brands.findAllByOrderByNameAsc().stream().map(BrandResponse::of).toList();
    }

    @Transactional
    public BrandResponse create(BrandRequest req, UUID actorId) {
        Brand b = new Brand();
        apply(b, req);
        if (req.slug() != null) {
            if (brands.existsBySlug(req.slug())) {
                throw new BusinessException(CatalogErrorCode.SLUG_ALREADY_EXISTS);
            }
            b.setSlug(req.slug());
        } else {
            b.setSlug(Slugs.unique(Slugs.of(req.name()), brands::existsBySlug));
        }
        brands.saveAndFlush(b);
        audit.log(actorId, "BRAND_CREATED", "Brand", b.getId(), null, Map.of("name", b.getName()), null);
        return BrandResponse.of(b);
    }

    @Transactional
    public BrandResponse update(UUID id, BrandRequest req, UUID actorId) {
        Brand b = brands.findById(id).orElseThrow(() -> new BusinessException(CatalogErrorCode.BRAND_NOT_FOUND));
        Map<String, Object> before = Map.of("name", b.getName(), "status", b.getStatus());
        apply(b, req);
        if (req.slug() != null) {
            if (brands.existsBySlugAndIdNot(req.slug(), id)) {
                throw new BusinessException(CatalogErrorCode.SLUG_ALREADY_EXISTS);
            }
            b.setSlug(req.slug());
        }
        brands.saveAndFlush(b);
        audit.log(actorId, "BRAND_UPDATED", "Brand", id, before,
                Map.of("name", b.getName(), "status", b.getStatus()), null);
        return BrandResponse.of(b);
    }

    private static void apply(Brand b, BrandRequest req) {
        b.setName(req.name().trim());
        b.setLogoUrl(req.logoUrl());
        if (req.status() != null) {
            b.setStatus(req.status());
        }
    }
}
