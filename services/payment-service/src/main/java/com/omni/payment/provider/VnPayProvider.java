package com.omni.payment.provider;

import com.omni.payment.entity.Payment;
import com.omni.payment.util.HmacSigner;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Cổng VNPay sandbox (API 2.1.0). Bật bằng PAYMENT_PROVIDER=VNPAY.
 * <ul>
 *   <li>Tham số vnp_* sắp xếp theo tên, URL-encode, ký HMAC-SHA512 bằng VNPAY_HASH_SECRET.</li>
 *   <li>vnp_Amount = số tiền × 100; ngày giờ theo GMT+7 (yyyyMMddHHmmss).</li>
 *   <li>vnp_TxnRef = paymentId bỏ dấu "-" (32 ký tự hex) → IPN đổi ngược ra paymentId.</li>
 * </ul>
 * Kết quả thanh toán CHỈ được xác nhận qua IPN (VnPayIpnController), không qua trang return.
 */
@Component
@ConditionalOnProperty(prefix = "omni.payment", name = "provider", havingValue = "VNPAY")
public class VnPayProvider implements PaymentProviderAdapter {

    public static final String ALGORITHM = "HmacSHA512";
    public static final ZoneId VN = ZoneId.of("Asia/Ho_Chi_Minh");
    public static final DateTimeFormatter VNP_TIME = DateTimeFormatter.ofPattern("yyyyMMddHHmmss").withZone(VN);
    private static final Logger log = LoggerFactory.getLogger(VnPayProvider.class);

    private final String tmnCode;
    private final String hashSecret;
    private final String payUrl;
    private final String apiUrl;
    private final String returnUrl;
    private final ObjectMapper objectMapper;
    private final RestClient client = RestClient.create();

    public VnPayProvider(@Value("${omni.payment.vnpay.tmn-code}") String tmnCode,
                         @Value("${omni.payment.vnpay.hash-secret}") String hashSecret,
                         @Value("${omni.payment.vnpay.pay-url}") String payUrl,
                         @Value("${omni.payment.vnpay.api-url}") String apiUrl,
                         @Value("${omni.payment.vnpay.return-url}") String returnUrl,
                         ObjectMapper objectMapper) {
        this.tmnCode = tmnCode;
        this.hashSecret = hashSecret;
        this.payUrl = payUrl;
        this.apiUrl = apiUrl;
        this.returnUrl = returnUrl;
        this.objectMapper = objectMapper;
    }

    @Override
    public String name() {
        return "VNPAY";
    }

    @Override
    public CheckoutSession createCheckout(Payment payment) {
        Instant now = Instant.now();
        Instant expires = payment.getExpiresAt() != null && payment.getExpiresAt().isAfter(now)
                ? payment.getExpiresAt() : now.plusSeconds(15 * 60);
        String txnRef = txnRef(payment.getId());

        Map<String, String> params = new TreeMap<>();
        params.put("vnp_Version", "2.1.0");
        params.put("vnp_Command", "pay");
        params.put("vnp_TmnCode", tmnCode);
        params.put("vnp_Amount", String.valueOf(payment.getAmount() * 100));
        params.put("vnp_CurrCode", "VND");
        params.put("vnp_TxnRef", txnRef);
        params.put("vnp_OrderInfo", "Thanh toan don hang " + payment.getOrderCode());
        params.put("vnp_OrderType", "other");
        params.put("vnp_Locale", "vn");
        params.put("vnp_ReturnUrl", returnUrl);
        params.put("vnp_IpAddr", "127.0.0.1");
        params.put("vnp_CreateDate", VNP_TIME.format(now));
        params.put("vnp_ExpireDate", VNP_TIME.format(expires));

        String query = canonicalQuery(params);
        String url = payUrl + "?" + query + "&vnp_SecureHash=" + HmacSigner.sign(ALGORITHM, hashSecret, query);
        return new CheckoutSession(url, txnRef);
    }

    /**
     * Hoàn tiền toàn phần qua API merchant_webapi (command=refund). providerRef của payment lúc này là
     * vnp_TransactionNo (IPN ghi vào). Sandbox có thể không hỗ trợ đầy đủ → lỗi thì trả success=false
     * (PaymentService để REFUND_PENDING, cần xử lý tay).
     */
    @Override
    public RefundResult refund(Payment payment, long amount, String reason) {
        try {
            Instant now = Instant.now();
            Map<String, String> body = new LinkedHashMap<>();
            body.put("vnp_RequestId", UUID.randomUUID().toString().replace("-", ""));
            body.put("vnp_Version", "2.1.0");
            body.put("vnp_Command", "refund");
            body.put("vnp_TmnCode", tmnCode);
            body.put("vnp_TransactionType", amount >= payment.getAmount() ? "02" : "03");
            body.put("vnp_TxnRef", txnRef(payment.getId()));
            body.put("vnp_Amount", String.valueOf(amount * 100));
            body.put("vnp_TransactionNo", payment.getProviderRef() == null ? "" : payment.getProviderRef());
            body.put("vnp_TransactionDate", VNP_TIME.format(
                    payment.getSucceededAt() != null ? payment.getSucceededAt() : payment.getCreatedAt()));
            body.put("vnp_CreateBy", "omni-system");
            body.put("vnp_CreateDate", VNP_TIME.format(now));
            body.put("vnp_IpAddr", "127.0.0.1");
            body.put("vnp_OrderInfo", "Hoan tien don hang " + payment.getOrderCode());
            // Thứ tự ký theo tài liệu refund 2.1.0, ngăn cách bằng "|"
            String data = String.join("|", body.get("vnp_RequestId"), body.get("vnp_Version"),
                    body.get("vnp_Command"), body.get("vnp_TmnCode"), body.get("vnp_TransactionType"),
                    body.get("vnp_TxnRef"), body.get("vnp_Amount"), body.get("vnp_TransactionNo"),
                    body.get("vnp_TransactionDate"), body.get("vnp_CreateBy"), body.get("vnp_CreateDate"),
                    body.get("vnp_IpAddr"), body.get("vnp_OrderInfo"));
            body.put("vnp_SecureHash", HmacSigner.sign(ALGORITHM, hashSecret, data));

            String response = client.post().uri(apiUrl).contentType(MediaType.APPLICATION_JSON)
                    .body(objectMapper.writeValueAsString(body)).retrieve().body(String.class);
            JsonNode json = objectMapper.readTree(response == null ? "{}" : response);
            String code = json.path("vnp_ResponseCode").asString("");
            if ("00".equals(code)) {
                return new RefundResult(true, json.path("vnp_TransactionNo").asString(null), null);
            }
            log.warn("VNPay refund trả mã {}: {}", code, json.path("vnp_Message").asString(""));
            return new RefundResult(false, null, "VNPay refund " + code + ": " + json.path("vnp_Message").asString(""));
        } catch (RuntimeException e) {
            log.warn("Gọi VNPay refund lỗi: {}", e.getMessage());
            return new RefundResult(false, null, "Gọi VNPay refund lỗi: " + e.getMessage());
        }
    }

    // ---------------------------------------------------------------- dùng chung với IPN

    /** Chuỗi ký theo chuẩn VNPay: key=URLEncode(value) nối "&", key sắp xếp tăng dần, bỏ giá trị rỗng. */
    public static String canonicalQuery(Map<String, String> params) {
        return new TreeMap<>(params).entrySet().stream()
                .filter(e -> e.getValue() != null && !e.getValue().isEmpty())
                .map(e -> encode(e.getKey()) + "=" + encode(e.getValue()))
                .collect(Collectors.joining("&"));
    }

    public boolean verify(Map<String, String> params, String secureHash) {
        return HmacSigner.verify(ALGORITHM, hashSecret, canonicalQuery(params), secureHash);
    }

    /** Kiểm chữ ký trên chuỗi query thô: giữ nguyên mã hóa VNPay gửi, bỏ vnp_SecureHash*, sắp xếp theo tên. */
    public boolean verifyRawQuery(String rawQuery, String secureHash) {
        if (rawQuery == null) {
            return false;
        }
        String data = java.util.Arrays.stream(rawQuery.split("&"))
                .filter(p -> p.startsWith("vnp_") && !p.startsWith("vnp_SecureHash"))
                .filter(p -> p.indexOf('=') > 0 && p.indexOf('=') < p.length() - 1)
                .sorted(java.util.Comparator.comparing(p -> p.substring(0, p.indexOf('='))))
                .collect(Collectors.joining("&"));
        return HmacSigner.verify(ALGORITHM, hashSecret, data, secureHash);
    }

    public static String txnRef(UUID paymentId) {
        return paymentId.toString().replace("-", "");
    }

    public static UUID paymentIdFromTxnRef(String txnRef) {
        if (txnRef == null || !txnRef.matches("[0-9a-fA-F]{32}")) {
            return null;
        }
        return UUID.fromString(txnRef.replaceFirst("(\\w{8})(\\w{4})(\\w{4})(\\w{4})(\\w{12})", "$1-$2-$3-$4-$5"));
    }

    private static String encode(String s) {
        return URLEncoder.encode(s, StandardCharsets.US_ASCII);
    }
}
