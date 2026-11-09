# Kiểm thử đầu-cuối (qua Gateway :8080)

Script Node.js (cần Node 18+, không cần cài thư viện). Yêu cầu: hạ tầng Docker đang chạy và các service đã bật.

| Script | Kiểm tra | Service cần chạy |
|---|---|---|
| `test_order.mjs` | Giỏ hàng, đặt hàng + Idempotency-Key, hủy đơn, Saga phía Order (giả lập event thanh toán qua RabbitMQ Management API) | gateway, identity, catalog, order |
| `test_saga.mjs` | Saga đầu-cuối Order ↔ Payment: thanh toán thành công/thất bại, bảo mật webhook (chữ ký, replay, trùng, sai tiền), hoàn tiền, tiền về sau khi hủy | + payment |
| `uc05.mjs [N]` | UC-05: N tài khoản (mặc định 100) cùng lúc mua SKU flash sale còn 1 cái → chỉ 1 thành công | gateway, identity, catalog, order |

```bash
node tests/e2e/test_order.mjs
```
```bash
MOCK_WEBHOOK_SECRET=<giá trị trong .env> node tests/e2e/test_saga.mjs
```
```bash
node tests/e2e/uc05.mjs 100
```

Lưu ý:
- Mỗi lần chạy tạo tài khoản test mới (`...@test.vn`) và đơn hàng mới trong DB dev.
- `uc05.mjs` chỉ đúng khi SKU flash sale còn 1: chạy lại thì phải chờ đơn thắng lần trước hết hạn giữ kho
  (`RESERVATION_TTL`) hoặc nhập lại kho bằng `POST /api/v1/inventory/stocks/{skuId}/adjust`.
- Khi chạy test nên nới rate limit: `RATE_LIMIT_LOGIN_PER_MINUTE=1000`, `RATE_LIMIT_DEFAULT_PER_SECOND=1000` cho gateway.
