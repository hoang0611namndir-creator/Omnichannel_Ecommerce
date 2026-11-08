package com.omni.catalog.product;

import com.omni.catalog.product.ProductDtos.ProductSummary;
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
 *   <li>Từ khóa: {@code search_vector @@ plainto_tsquery('simple', q)} (tên trọng số A, mô tả B)
 *       HOẶC tên chứa chuỗi q (bắt được từ gõ dở như "ao th").</li>
 *   <li>Lọc danh mục gồm cả danh mục con (CTE đệ quy).</li>
 *   <li>Giá lấy theo SKU ACTIVE rẻ nhất của sản phẩm.</li>
 * </ul>
 */
@Repository
public class ProductSearchRepository {

    public enum Sort { RELEVANCE, NEWEST, PRICE_ASC, PRICE_DESC, NAME }

    public record Criteria(String q, UUID categoryId, UUID brandId, Long minPrice, Long maxPrice,
                           ProductStatus status, boolean onlySellable, Sort sort, int page, int size) {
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
        if (c.categoryId() != null) {
            sql.append("""
                    WITH RECURSIVE cat_tree AS (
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
                       pr.min_price, pr.max_price,
                       (SELECT i.url FROM product_images i WHERE i.product_id = p.id
                        ORDER BY i.is_primary DESC, i.sort_order, i.created_at LIMIT 1) AS image_url,
                       %s AS rank,
                       count(*) OVER () AS total
                FROM products p
                %s JOIN (
                    SELECT s.product_id, min(s.price) AS min_price, max(s.price) AS max_price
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
            where.add("(p.search_vector @@ plainto_tsquery('simple', :q) OR p.name ILIKE :like ESCAPE '\\')");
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
                    rs.getString("image_url"));
        });
        if (items.isEmpty() && c.page() > 0) {
            total[0] = countOnly(c);
        }
        return PageResponse.of(items, c.page(), c.size(), total[0]);
    }

    /** Trang vượt quá cuối không trả dòng nào → đếm riêng để vẫn có totalItems. */
    private long countOnly(Criteria c) {
        PageResponse<ProductSummary> first = search(new Criteria(c.q(), c.categoryId(), c.brandId(), c.minPrice(),
                c.maxPrice(), c.status(), c.onlySellable(), c.sort(), 0, 1));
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
