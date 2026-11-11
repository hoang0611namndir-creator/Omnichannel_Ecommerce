package com.omni.catalog.service;


import com.omni.catalog.entity.Category;
import com.omni.catalog.repository.CategoryRepository;
import com.omni.catalog.exception.CatalogErrorCode;
import com.omni.catalog.entity.ActiveStatus;
import com.omni.catalog.util.Slugs;
import com.omni.common.api.BusinessException;
import com.omni.common.audit.AuditLogger;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

@Service
public class CategoryService {

    private final CategoryRepository categories;
    private final AuditLogger audit;

    public CategoryService(CategoryRepository categories, AuditLogger audit) {
        this.categories = categories;
        this.audit = audit;
    }

    public record CategoryRequest(
            @NotBlank @Size(max = 150) String name,
            @Size(max = 160) @Pattern(regexp = Slugs.PATTERN, message = "slug chỉ gồm a-z, 0-9 và dấu -") String slug,
            UUID parentId,
            Integer sortOrder,
            ActiveStatus status) {
    }

    public record CategoryResponse(UUID id, UUID parentId, String name, String slug, ActiveStatus status,
                                   int sortOrder, List<CategoryResponse> children) {
        static CategoryResponse of(Category c, List<CategoryResponse> children) {
            return new CategoryResponse(c.getId(), c.getParentId(), c.getName(), c.getSlug(), c.getStatus(),
                    c.getSortOrder(), children);
        }
    }

    /** Cây danh mục ACTIVE cho khách. Danh mục con của danh mục INACTIVE cũng bị ẩn. */
    @Transactional(readOnly = true)
    public List<CategoryResponse> activeTree() {
        return buildTree(categories.findByStatusOrderBySortOrderAscNameAsc(ActiveStatus.ACTIVE));
    }

    @Transactional(readOnly = true)
    public List<CategoryResponse> fullTree() {
        return buildTree(categories.findAllOrdered());
    }

    @Transactional
    public CategoryResponse create(CategoryRequest req, UUID actorId) {
        Category c = new Category();
        apply(c, req);
        c.setSlug(resolveSlug(req, null));
        saveChecked(c);
        audit.log(actorId, "CATEGORY_CREATED", "Category", c.getId(), null, Map.of("name", c.getName()), null);
        return CategoryResponse.of(c, List.of());
    }

    @Transactional
    public CategoryResponse update(UUID id, CategoryRequest req, UUID actorId) {
        Category c = categories.findById(id)
                .orElseThrow(() -> new BusinessException(CatalogErrorCode.CATEGORY_NOT_FOUND));
        if (Objects.equals(req.parentId(), id)) {
            throw new BusinessException(CatalogErrorCode.CATEGORY_CYCLE);
        }
        Map<String, Object> before = Map.of("name", c.getName(), "slug", c.getSlug(), "status", c.getStatus());
        apply(c, req);
        if (req.slug() != null) {
            c.setSlug(resolveSlug(req, id));
        }
        saveChecked(c);
        audit.log(actorId, "CATEGORY_UPDATED", "Category", id, before,
                Map.of("name", c.getName(), "slug", c.getSlug(), "status", c.getStatus()), null);
        return CategoryResponse.of(c, List.of());
    }

    private void apply(Category c, CategoryRequest req) {
        if (req.parentId() != null && !categories.existsById(req.parentId())) {
            throw new BusinessException(CatalogErrorCode.CATEGORY_NOT_FOUND, "Danh mục cha không tồn tại");
        }
        c.setName(req.name().trim());
        c.setParentId(req.parentId());
        if (req.sortOrder() != null) {
            c.setSortOrder(req.sortOrder());
        }
        if (req.status() != null) {
            c.setStatus(req.status());
        }
    }

    private String resolveSlug(CategoryRequest req, UUID selfId) {
        if (req.slug() != null) {
            boolean taken = selfId == null ? categories.existsBySlug(req.slug())
                    : categories.existsBySlugAndIdNot(req.slug(), selfId);
            if (taken) {
                throw new BusinessException(CatalogErrorCode.SLUG_ALREADY_EXISTS);
            }
            return req.slug();
        }
        return Slugs.unique(Slugs.of(req.name()), categories::existsBySlug);
    }

    /** Trigger prevent_category_cycle trong DB chặn A → B → A; đổi lỗi DB thành lỗi nghiệp vụ. */
    private void saveChecked(Category c) {
        try {
            categories.saveAndFlush(c);
        } catch (DataAccessException e) {
            if (String.valueOf(e.getMostSpecificCause().getMessage()).contains("cycle")) {
                throw new BusinessException(CatalogErrorCode.CATEGORY_CYCLE);
            }
            throw e;
        }
    }

    private static List<CategoryResponse> buildTree(List<Category> all) {
        Map<UUID, List<Category>> byParent = new HashMap<>();
        java.util.Set<UUID> ids = new java.util.HashSet<>();
        for (Category c : all) {
            ids.add(c.getId());
        }
        List<Category> roots = new ArrayList<>();
        for (Category c : all) {
            if (c.getParentId() == null) {
                roots.add(c);
            } else if (ids.contains(c.getParentId())) {
                byParent.computeIfAbsent(c.getParentId(), k -> new ArrayList<>()).add(c);
            }
            // cha không nằm trong danh sách (vd. INACTIVE) → ẩn cả nhánh
        }
        return roots.stream().map(r -> toNode(r, byParent)).toList();
    }

    private static CategoryResponse toNode(Category c, Map<UUID, List<Category>> byParent) {
        List<CategoryResponse> children = byParent.getOrDefault(c.getId(), List.of()).stream()
                .map(child -> toNode(child, byParent)).toList();
        return CategoryResponse.of(c, children);
    }
}
