package com.omni.catalog.repository;


import com.omni.catalog.entity.ProductStatus;
import com.omni.catalog.dto.ProductDtos.ProductSummary;
import com.omni.common.api.PageResponse;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Tìm kiếm / lọc sản phẩm bằng SQL thuần (full-text search PostgreSQL thay Elasticsearch).
 * <ul>
 *   <li>Từ khóa (FR-CAT-014): full-text trên tên (A) + mô tả (B) + tên thương hiệu + tên danh mục,
 *       HOẶC tên / thương hiệu / danh mục chứa chuỗi q (bắt từ gõ dở như "ao th"),
 *       HOẶC mã SKU đang bán chứa q ("X1-128").</li>
 *   <li>Lọc danh mục gồm cả danh mục con (CTE đệ quy).</li>
 *   <li>Lọc còn hàng / thuộc tính biến thể (FR-CAT-015): phải có ÍT NHẤT MỘT SKU ACTIVE thỏa CÙNG LÚC mọi điều kiện
 *       (vd. color=Đen VÀ còn hàng — không lấy sản phẩm có SKU đen hết hàng + SKU trắng còn hàng).</li>
 *   <li>Giá lấy theo SKU ACTIVE rẻ nhất của sản phẩm.</li>
 * </ul>
 */
@Repository
public class ProductSearchRepository {

    public enum Sort { RELEVANCE, NEWEST, PRICE_ASC, PRICE_DESC, NAME }

    /**
     * @param inStock        true = chỉ sản phẩm có SKU còn hàng; null = không lọc
     * @param attributesJson JSON object thuộc tính biến thể cần khớp, vd. {"color":"Đen","size":"M"}; null = không lọc
     */
    public record Criteria(String q, UUID categoryId, UUID brandId, Long minPrice, Long maxPrice,
                           ProductStatus status, boolean onlySellable, Boolean inStock, String attributesJson,
                           Sort sort, int page, int size) {
    }

    private final NamedParameterJdbcTemplate jdbc;

    public ProductSearchRepository(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public PageResponse<ProductSummary> search(Criteria c) {
        MapSqlParameterSource params = new MapSqlParameterSource();
        List<String> where = new ArrayList<>();
        String q = c.q() == null ? null : c.q().trim();
        boolean hasQuery = q != null && !q.isEmpty();

        StringBuilder sql = new StringBuilder();
        // cat_path: tên danh mục kèm mọi danh mục cha ("Thời trang Áo") → tìm "Thời trang" ra cả sản phẩm trong "Áo"
        sql.append("""
                WITH RECURSIVE cat_path AS (
                    SELECT id, name::text AS path FROM categories WHERE parent_id IS NULL
                    UNION ALL
                    SELECT ch.id, cp.path || ' ' || ch.name FROM categories ch JOIN cat_path cp ON ch.parent_id = cp.id
                )
                """);
        if (c.categoryId() != null) {
            sql.append("""
                    , cat_tree AS (
                        SELECT id FROM categories WHERE id = :categoryId
                        UNION ALL
                        SELECT ch.id FROM categories ch JOIN cat_tree t ON ch.parent_id = t.id
                    )
                    """);
            params.addValue("categoryId", c.categoryId());
            where.add("p.category_id IN (SELECT id FROM cat_tree)");
        }
        sql.append("""
                SELECT p.id, p.name, p.slug, p.status, p.category_id, p.brand_id, p.created_at,
                       pr.min_price, pr.max_price, COALESCE(pr.in_stock, false) AS in_stock,
                       (SELECT i.url FROM product_images i WHERE i.product_id = p.id
                        ORDER BY i.is_primary DESC, i.sort_order, i.created_at LIMIT 1) AS image_url,
                       %s AS rank,
                       count(*) OVER () AS total
                FROM products p
                LEFT JOIN brands b ON b.id = p.brand_id
                LEFT JOIN cat_path cat ON cat.id = p.category_id
                %s JOIN (
                    SELECT s.product_id, min(s.price) AS min_price, max(s.price) AS max_price,
                           bool_or(s.in_stock) AS in_stock
                    FROM skus s WHERE s.status = 'ACTIVE' GROUP BY s.product_id
                ) pr ON pr.product_id = p.id
                """.formatted(
                hasQuery ? "ts_rank(p.search_vector, plainto_tsquery('simple', :q))" : "0",
                c.onlySellable() ? "" : "LEFT"));

        if (c.status() != null) {
            where.add("p.status = :status");
            params.addValue("status", c.status().name());
        }
        if (hasQuery) {
            where.add("""
                    ((p.search_vector || to_tsvector('simple', coalesce(b.name, '') || ' ' || coalesce(cat.path, '')))
                         @@ plainto_tsquery('simple', :q)
                     OR p.name ILIKE :like ESCAPE '\\' OR b.name ILIKE :like ESCAPE '\\'
                     OR cat.path ILIKE :like ESCAPE '\\'
                     OR EXISTS (SELECT 1 FROM skus sq WHERE sq.product_id = p.id AND sq.status = 'ACTIVE'
                                AND sq.sku_code ILIKE :like ESCAPE '\\'))""");
            params.addValue("q", q);
            params.addValue("like", "%" + q.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%");
        }
        if (c.brandId() != null) {
            where.add("p.brand_id = :brandId");
            params.addValue("brandId", c.brandId());
        }
        if (c.minPrice() != null) {
            where.add("pr.min_price >= :minPrice");
            params.addValue("minPrice", c.minPrice());
        }
        if (c.maxPrice() != null) {
            where.add("pr.min_price <= :maxPrice");
            params.addValue("maxPrice", c.maxPrice());
        }
        List<String> skuConditions = new ArrayList<>();
        if (Boolean.TRUE.equals(c.inStock())) {
            skuConditions.add("sf.in_stock");
        }
        if (c.attributesJson() != null) {
            skuConditions.add("sf.attributes @> CAST(:attrs AS jsonb)");
            params.addValue("attrs", c.attributesJson());
        }
        if (!skuConditions.isEmpty()) {
            where.add("EXISTS (SELECT 1 FROM skus sf WHERE sf.product_id = p.id AND sf.status = 'ACTIVE' AND "
                    + String.join(" AND ", skuConditions) + ")");
        }
        if (!where.isEmpty()) {
            sql.append("WHERE ").append(String.join(" AND ", where)).append('\n');
        }
        sql.append("ORDER BY ").append(orderBy(c.sort(), hasQuery)).append(", p.id\n");
        sql.append("LIMIT :limit OFFSET :offset");
        params.addValue("limit", c.size());
        params.addValue("offset", (long) c.page() * c.size());

        long[] total = {0};
        List<ProductSummary> items = jdbc.query(sql.toString(), params, (rs, i) -> {
            total[0] = rs.getLong("total");
            return new ProductSummary(
                    rs.getObject("id", UUID.class),
                    rs.getString("name"),
                    rs.getString("slug"),
                    ProductStatus.valueOf(rs.getString("status")),
                    rs.getObject("category_id", UUID.class),
                    rs.getObject("brand_id", UUID.class),
                    (Long) rs.getObject("min_price"),
                    (Long) rs.getObject("max_price"),
                    rs.getString("image_url"),
                    rs.getBoolean("in_stock"));
        });
        if (items.isEmpty() && c.page() > 0) {
            total[0] = countOnly(c);
        }
        return PageResponse.of(items, c.page(), c.size(), total[0]);
    }

    /** Trang vượt quá cuối không trả dòng nào → đếm riêng để vẫn có totalItems. */
    private long countOnly(Criteria c) {
        PageResponse<ProductSummary> first = search(new Criteria(c.q(), c.categoryId(), c.brandId(), c.minPrice(),
                c.maxPrice(), c.status(), c.onlySellable(), c.inStock(), c.attributesJson(), c.sort(), 0, 1));
        return first.totalItems();
    }

    private static String orderBy(Sort sort, boolean hasQuery) {
        Sort effective = sort == null ? (hasQuery ? Sort.RELEVANCE : Sort.NEWEST) : sort;
        return switch (effective) {
            case RELEVANCE -> hasQuery ? "rank DESC, p.created_at DESC" : "p.created_at DESC";
            case NEWEST -> "p.created_at DESC";
            case PRICE_ASC -> "pr.min_price ASC NULLS LAST";
            case PRICE_DESC -> "pr.min_price DESC NULLS LAST";
            case NAME -> "p.name ASC";
        };
    }
}
