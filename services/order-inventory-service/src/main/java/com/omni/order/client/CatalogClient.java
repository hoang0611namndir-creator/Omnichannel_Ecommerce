package com.omni.order.client;

import com.omni.common.api.BusinessException;
import com.omni.common.web.CorrelationId;
import com.omni.order.exception.OrderErrorCode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Gọi đồng bộ Catalog service (REST) để lấy giá / trạng thái SKU.
 * Gọi thẳng service (không qua Gateway) — trong mạng nội bộ; truyền correlationId để trace xuyên service.
 * Timeout ngắn: Catalog chậm → báo lỗi 503 cho khách thay vì treo request đặt hàng.
 */
@Component
public class CatalogClient {

    private static final Logger log = LoggerFactory.getLogger(CatalogClient.class);

    /** Khớp ProductDtos.SkuInfo bên Catalog (chỉ các field Order cần). */
    public record SkuInfo(UUID skuId, String skuCode, UUID productId, String productName,
                          Map<String, Object> attributes, long price, String currency, int maxOrderQty,
                          boolean sellable, String imageUrl) {
    }

    private final RestClient client;

    public CatalogClient(@Value("${omni.order.catalog-url}") String baseUrl) {
        HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(http);
        factory.setReadTimeout(Duration.ofSeconds(3));
        this.client = RestClient.builder().baseUrl(baseUrl).requestFactory(factory).build();
    }

    /** @return map skuId → thông tin; SKU không tồn tại thì không có trong map. */
    public Map<UUID, SkuInfo> getSkus(Collection<UUID> skuIds) {
        if (skuIds.isEmpty()) {
            return Map.of();
        }
        String ids = skuIds.stream().map(UUID::toString).distinct().collect(Collectors.joining(","));
        try {
            List<SkuInfo> result = client.get()
                    .uri(uri -> uri.path("/api/v1/catalog/skus").queryParam("ids", ids).build())
                    .headers(h -> {
                        String cid = CorrelationId.current();
                        if (cid != null) {
                            h.set(CorrelationId.HEADER, cid);
                        }
                    })
                    .retrieve()
                    .body(new ParameterizedTypeReference<List<SkuInfo>>() {
                    });
            return result == null ? Map.of()
                    : result.stream().collect(Collectors.toMap(SkuInfo::skuId, Function.identity()));
        } catch (RestClientException e) {
            log.warn("Gọi Catalog lỗi: {}", e.getMessage());
            throw new BusinessException(OrderErrorCode.UPSTREAM_UNAVAILABLE);
        }
    }
}
