# Danh sách test case Postman — Omni E-commerce

> Sinh tự động từ `Omni.postman_collection.json` bằng `node tests/postman/build-test-list.mjs`. Chạy bằng Newman.

- `{{baseUrl}}` = `http://localhost:8080/api/v1` (environment **Omni Local**).
- Cột **Token**: `—` = không cần token; *Khách A* = `{{token}}`; *Khách B* = `{{otherToken}}`; *Admin* = `{{adminToken}}`.
- Biến `{{orderId}}`, `{{paymentId}}`... do test case trước tự lưu → chạy theo thứ tự thư mục **00 → 10**.
- Test case tên **[Lỗi]** mong đợi hệ thống trả lỗi — PASS khi đúng mã HTTP và `code`.
- Request có ⏱ chờ 1–3 s trước khi gửi (đợi event đi qua RabbitMQ).

## Mục lục
- [00 Chuẩn bị (chạy đầu tiên)](#00-chuẩn-bị-chạy-đầu-tiên)
- [01 Tài khoản (Identity)](#01-tài-khoản-identity)
- [02 Sản phẩm (Catalog)](#02-sản-phẩm-catalog)
- [03 Giỏ hàng](#03-giỏ-hàng)
- [04 Đặt hàng + Idempotency](#04-đặt-hàng--idempotency)
- [05 Thanh toán thành công (Saga)](#05-thanh-toán-thành-công-saga)
- [06 Thanh toán thất bại → bù trừ](#06-thanh-toán-thất-bại--bù-trừ)
- [07 Hủy đơn đã thanh toán → hoàn tiền](#07-hủy-đơn-đã-thanh-toán--hoàn-tiền)
- [08 Vận hành đơn (nhân viên)](#08-vận-hành-đơn-nhân-viên)
- [09 Kho](#09-kho)
- [10 Bảo mật webhook](#10-bảo-mật-webhook)
- [11 Nghiệp vụ bổ sung (SRS)](#11-nghiệp-vụ-bổ-sung-srs)
- [12 Email thông báo (MailHog)](#12-email-thông-báo-mailhog)

## 00 Chuẩn bị (chạy đầu tiên)

Tạo khách A, khách B và đăng nhập admin. Lưu token vào environment.

| # | Test case | Method | URL | Token | Body / Header | Mong đợi |
|---|---|---|---|---|---|---|
| 1 | Đăng ký khách A | POST | `/auth/register` | — | `{"email":"{{customerEmail}}","password":"{{password}}","fullName":"Khách A Postman","phone":null}` | HTTP 201; Tự gán vai trò CUSTOMER |
| 2 | Đăng nhập khách A | POST | `/auth/login` | — | `{"email":"{{customerEmail}}","password":"{{password}}"}` | HTTP 200; Có accessToken |
| 3 | Đăng ký + đăng nhập khách B | POST | `/auth/register` | — | `{"email":"{{otherEmail}}","password":"{{password}}","fullName":"Khách B Postman"}` | HTTP 201 |
| 4 | Đăng nhập admin | POST | `/auth/login` | — | `{"email":"admin@omni.local","password":"Admin@123"}` | HTTP 200; Có vai trò ADMIN |

## 01 Tài khoản (Identity)

Hồ sơ, sổ địa chỉ, refresh token, các lỗi xác thực / phân quyền.

| # | Test case | Method | URL | Token | Body / Header | Mong đợi |
|---|---|---|---|---|---|---|
| 5 | Xem hồ sơ của tôi | GET | `/users/me` | Khách A | — | HTTP 200; Đúng email |
| 6 | Sửa hồ sơ | PATCH | `/users/me` | Khách A | `{"fullName":"Khách A Đã Sửa"}` | HTTP 200; Tên mới |
| 7 | Thêm địa chỉ (tự thành mặc định) | POST | `/users/me/addresses` | Khách A | `{"recipientName":"Nguyễn Văn Postman","phone":"0912345678","addressLine":"1 Lê Lợi","ward":"Bến Nghé","district":"Quận 1","province":"TP HCM"}` | HTTP 201; Là địa chỉ mặc định |
| 8 | Danh sách địa chỉ | GET | `/users/me/addresses` | Khách A | — | HTTP 200; Có ít nhất 1 địa chỉ |
| 9 | Refresh token (xoay vòng) | POST | `/auth/refresh` | — | `{"refreshToken":"{{refreshToken}}"}` | HTTP 200 |
| 10 | [Lỗi] Dùng lại refresh token cũ → thu hồi cả phiên | POST | `/auth/refresh` | — | `{"refreshToken":"{{oldRefreshToken}}"}` | HTTP 401; code = REFRESH_TOKEN_REUSED |
| 11 | [Lỗi] Access token đang dùng cũng bị chặn ngay | GET | `/users/me` | Khách A | — | HTTP 401; code = AUTHENTICATION_REQUIRED |
| 12 | Đăng nhập lại khách A (lấy token mới) | POST | `/auth/login` | — | `{"email":"{{customerEmail}}","password":"{{password}}"}` | HTTP 200 |
| 13 | [Lỗi] Đăng ký trùng email | POST | `/auth/register` | — | `{"email":"{{customerEmail}}","password":"{{password}}","fullName":"Trùng"}` | HTTP 409; code = EMAIL_ALREADY_EXISTS |
| 14 | [Lỗi] Dữ liệu đăng ký sai | POST | `/auth/register` | — | `{"email":"khong-phai-email","password":"123","fullName":""}` | HTTP 400; code = VALIDATION_ERROR; Báo lỗi từng trường |
| 15 | [Lỗi] Sai mật khẩu | POST | `/auth/login` | — | `{"email":"{{customerEmail}}","password":"SaiMatKhau1"}` | HTTP 401; code = INVALID_CREDENTIALS |
| 16 | [Lỗi] Không có token | GET | `/users/me` | — | — | HTTP 401; code = AUTHENTICATION_REQUIRED |
| 17 | [Lỗi] Khách gọi API admin | GET | `/users` | Khách A | — | HTTP 403; code = ACCESS_DENIED |
| 18 | Admin tìm user | GET | `/users?q={{customerEmail}}` | Admin | — | HTTP 200; Tìm thấy khách A |

## 02 Sản phẩm (Catalog)

API công khai + quản trị sản phẩm/SKU.

| # | Test case | Method | URL | Token | Body / Header | Mong đợi |
|---|---|---|---|---|---|---|
| 19 | Cây danh mục | GET | `/catalog/categories` | — | — | HTTP 200; Có danh mục gốc |
| 20 | Thương hiệu | GET | `/catalog/brands` | — | — | HTTP 200 |
| 21 | Danh sách sản phẩm (giá tăng dần) | GET | `/catalog/products?sort=PRICE_ASC&size=5` | — | — | HTTP 200; Sắp xếp đúng |
| 22 | Tìm "tai nghe" | GET | `/catalog/products?q=tai nghe` | — | — | HTTP 200; Ra tai nghe B2 |
| 23 | Lọc danh mục Thời trang (gồm danh mục con) | GET | `/catalog/products?categoryId=a0000000-0000-0000-0000-000000000001` | — | — | HTTP 200; Có cả áo và quần |
| 24 | Chi tiết theo slug | GET | `/catalog/products/ao-thun-cotton-nam` | — | — | HTTP 200; Có SKU |
| 25 | Tra nhiều SKU (dùng cho Order) | GET | `/catalog/skus?ids=d0000000-0000-0000-0000-000000000011,d0000000-0000-0000-0000-000000000041` | — | — | HTTP 200; Trả 2 SKU |
| 26 | [Lỗi] Tham số sai kiểu | GET | `/catalog/products?categoryId=abc` | — | — | HTTP 400; code = VALIDATION_ERROR |
| 27 | [Lỗi] Khách gọi API quản trị catalog | GET | `/catalog/admin/products` | Khách A | — | HTTP 403 |
| 28 | Admin tạo sản phẩm (DRAFT) | POST | `/catalog/admin/products` | Admin | `{"name":"Sạc nhanh Postman 65W","description":"Tạo từ Postman","categoryId":"a0000000-0000-0000-0000-000000000006","brandId":"b0000000-0000-0000-0000-000000000002"}` | HTTP 201; Trạng thái DRAFT |
| 29 | [Lỗi] Xuất bản khi chưa có SKU | POST | `/catalog/admin/products/{{productId}}/publish` | Admin | — | HTTP 422; code = PRODUCT_NOT_PUBLISHABLE |
| 30 | Admin thêm SKU | POST | `/catalog/admin/products/{{productId}}/skus` | Admin | `{"skuCode":"{{newSkuCode}}","attributes":{"power":"65W"},"price":350000,"maxOrderQty":3}` | HTTP 201; Mã SKU tự viết hoa |
| 31 | Admin xuất bản | POST | `/catalog/admin/products/{{productId}}/publish` | Admin | — | HTTP 200; PUBLISHED |
| 32 | Admin đổi giá SKU | PATCH | `/catalog/admin/skus/{{newSkuId}}` | Admin | `{"price":299000}` | HTTP 200; Giá mới |
| 33 | Khách xem sản phẩm vừa xuất bản | GET | `/catalog/products/{{productSlug}}` | — | — | HTTP 200; Giá thấp nhất = giá mới |

## 03 Giỏ hàng

Giỏ không lưu giá: mỗi lần xem lấy giá + tồn mới từ Catalog/kho.

| # | Test case | Method | URL | Token | Body / Header | Mong đợi |
|---|---|---|---|---|---|---|
| 34 | Thêm tai nghe B2 x2 | PUT | `/cart/items` | Khách A | `{"skuId":"d0000000-0000-0000-0000-000000000041","quantity":2}` | HTTP 200 |
| 35 | Thêm áo thun x1 | PUT | `/cart/items` | Khách A | `{"skuId":"d0000000-0000-0000-0000-000000000011","quantity":1}` | HTTP 200; Tạm tính = 2×890k + 199k |
| 36 | Bỏ áo khỏi giỏ | DELETE | `/cart/items/d0000000-0000-0000-0000-000000000011` | Khách A | — | HTTP 200; Còn 1 dòng |
| 37 | Xem giỏ | GET | `/cart` | Khách A | — | HTTP 200; Sẵn sàng thanh toán |
| 38 | [Lỗi] Vượt giới hạn mỗi đơn (B2 tối đa 5) | PUT | `/cart/items` | Khách A | `{"skuId":"d0000000-0000-0000-0000-000000000041","quantity":6}` | HTTP 422; code = QUANTITY_EXCEEDS_LIMIT |

## 04 Đặt hàng + Idempotency

Đặt từ giỏ, gửi lại cùng Idempotency-Key, phân quyền xem đơn.

| # | Test case | Method | URL | Token | Body / Header | Mong đợi |
|---|---|---|---|---|---|---|
| 39 | [Lỗi] Thiếu Idempotency-Key | POST | `/orders` | Khách A | `{"shippingAddress":{"recipientName":"Nguyễn Văn Postman","phone":"0912345678","addressLine":"1 Lê Lợi","ward":"Bến Nghé","district":"Quận 1","province":"TP HCM"}}` | HTTP 400; code = IDEMPOTENCY_KEY_REQUIRED |
| 40 | Đặt hàng từ giỏ | POST | `/orders` | Khách A | Header `Idempotency-Key: {{idemKey}}`<br>`{"shippingAddress":{"recipientName":"Nguyễn Văn Postman","phone":"0912345678","addressLine":"1 Lê Lợi","ward":"Bến Nghé","district":"Quận 1","province":"TP HCM"},"note":"Giao giờ hành chính"}` | HTTP 201; PENDING; Tổng tiền tính ở server |
| 41 | Gửi lại cùng key + cùng nội dung → trả đơn cũ | POST | `/orders` | Khách A | Header `Idempotency-Key: {{idemKey}}`<br>`{"shippingAddress":{"recipientName":"Nguyễn Văn Postman","phone":"0912345678","addressLine":"1 Lê Lợi","ward":"Bến Nghé","district":"Quận 1","province":"TP HCM"},"note":"Giao giờ hành chính"}` | HTTP 200; Cùng mã đơn; Header Idempotent-Replayed |
| 42 | [Lỗi] Cùng key, khác nội dung | POST | `/orders` | Khách A | Header `Idempotency-Key: {{idemKey}}`<br>`{"shippingAddress":{"recipientName":"Nguyễn Văn Postman","phone":"0912345678","addressLine":"1 Lê Lợi","ward":"Bến Nghé","district":"Quận 1","province":"TP HCM"},"note":"Ghi chú khác"}` | HTTP 409; code = IDEMPOTENCY_KEY_REUSED |
| 43 | Xem đơn vừa đặt | GET | `/orders/{{orderId}}` | Khách A | — | HTTP 200; Có lịch sử trạng thái |
| 44 | Danh sách đơn của tôi | GET | `/orders` | Khách A | — | HTTP 200; Có đơn |
| 45 | [Lỗi] Khách B xem đơn của A | GET | `/orders/{{orderId}}` | Khách B | — | HTTP 404; code = ORDER_NOT_FOUND |
| 46 | [Lỗi] Mua quá giới hạn (X1 tối đa 2) | POST | `/orders` | Khách A | Header `Idempotency-Key: {{tmpKey}}`<br>`{"items":[{"skuId":"d0000000-0000-0000-0000-000000000031","quantity":3}],"shippingAddress":{"recipientName":"Nguyễn Văn Postman","phone":"0912345678","addressLine":"1 Lê Lợi","ward":"Bến Nghé","district":"Quận 1","province":"TP HCM"}}` | HTTP 422; code = QUANTITY_EXCEEDS_LIMIT |

## 05 Thanh toán thành công (Saga)

order.created → Payment tạo giao dịch → khách trả tiền → webhook → payment.succeeded → đơn CONFIRMED.

| # | Test case | Method | URL | Token | Body / Header | Mong đợi |
|---|---|---|---|---|---|---|
| 47 | Lấy giao dịch của đơn ⏱ | GET | `/payments/orders/{{orderId}}` | Khách A | — | HTTP 200; PENDING |
| 48 | Khách bấm "Thành công" trên cổng giả | POST | `/payments/{{paymentId}}/mock/success` | Khách A | — | HTTP 202 |
| 49 | Kiểm tra đơn đã CONFIRMED ⏱ | GET | `/orders/{{orderId}}` | Khách A | — | HTTP 200; Đơn CONFIRMED; Đã thanh toán |
| 50 | Xem giao dịch (có bước WEBHOOK) | GET | `/payments/{{paymentId}}` | Khách A | — | HTTP 200; SUCCEEDED; Lịch sử có WEBHOOK |
| 51 | [Lỗi] Khách B xem giao dịch của A | GET | `/payments/{{paymentId}}` | Khách B | — | HTTP 404 |

## 06 Thanh toán thất bại → bù trừ

payment.failed → đơn CANCELLED + nhả kho.

| # | Test case | Method | URL | Token | Body / Header | Mong đợi |
|---|---|---|---|---|---|---|
| 52 | Ghi nhận tồn kho B2 trước | GET | `/inventory/availability?skuIds=d0000000-0000-0000-0000-000000000041` | — | — | HTTP 200 |
| 53 | Mua ngay B2 x1 | POST | `/orders` | Khách A | Header `Idempotency-Key: {{idemKey}}`<br>`{"items":[{"skuId":"d0000000-0000-0000-0000-000000000041","quantity":1}],"shippingAddress":{"recipientName":"Nguyễn Văn Postman","phone":"0912345678","addressLine":"1 Lê Lợi","ward":"Bến Nghé","district":"Quận 1","province":"TP HCM"}}` | HTTP 201 |
| 54 | Lấy giao dịch ⏱ | GET | `/payments/orders/{{failOrderId}}` | Khách A | — | HTTP 200 |
| 55 | Khách bấm "Thất bại" | POST | `/payments/{{failPaymentId}}/mock/fail` | Khách A | — | HTTP 202 |
| 56 | Kiểm tra đơn bị hủy ⏱ | GET | `/orders/{{failOrderId}}` | Khách A | — | HTTP 200; CANCELLED; Thanh toán FAILED |
| 57 | Kho đã được nhả lại | GET | `/inventory/availability?skuIds=d0000000-0000-0000-0000-000000000041` | — | — | HTTP 200; Tồn kho như trước |
| 58 | [Lỗi] Thanh toán lại giao dịch đã FAILED | POST | `/payments/{{failPaymentId}}/mock/success` | Khách A | — | HTTP 409; code = PAYMENT_NOT_PENDING |

## 07 Hủy đơn đã thanh toán → hoàn tiền

Hủy đơn CONFIRMED (của folder 05) → trả kho + order.cancelled{refundRequired} → Payment hoàn tiền → refund.completed.

| # | Test case | Method | URL | Token | Body / Header | Mong đợi |
|---|---|---|---|---|---|---|
| 59 | Hủy đơn đã thanh toán | POST | `/orders/{{orderId}}/cancel` | Khách A | `{"reason":"Đổi ý sau khi trả tiền"}` | HTTP 200; CANCELLED; Chờ hoàn tiền |
| 60 | Kiểm tra đã hoàn tiền ⏱ | GET | `/orders/{{orderId}}` | Khách A | — | HTTP 200; REFUNDED |
| 61 | Giao dịch REFUNDED | GET | `/payments/{{paymentId}}` | Khách A | — | HTTP 200; REFUNDED; Hoàn đủ tiền |
| 62 | Hủy lần 2 → idempotent, trả kết quả cũ | POST | `/orders/{{orderId}}/cancel` | Khách A | `{}` | HTTP 200; Vẫn CANCELLED; Không hoàn tiền lần 2 |

## 08 Vận hành đơn (nhân viên)

Đặt + thanh toán → admin giao hàng → hoàn tất. Khách không hủy được đơn đang giao.

| # | Test case | Method | URL | Token | Body / Header | Mong đợi |
|---|---|---|---|---|---|---|
| 63 | Mua ngay B2 x1 | POST | `/orders` | Khách A | Header `Idempotency-Key: {{idemKey}}`<br>`{"items":[{"skuId":"d0000000-0000-0000-0000-000000000041","quantity":1}],"shippingAddress":{"recipientName":"Nguyễn Văn Postman","phone":"0912345678","addressLine":"1 Lê Lợi","ward":"Bến Nghé","district":"Quận 1","province":"TP HCM"}}` | HTTP 201 |
| 64 | Lấy giao dịch ⏱ | GET | `/payments/orders/{{shipOrderId}}` | Khách A | — | HTTP 200 |
| 65 | Thanh toán thành công | POST | `/payments/{{shipPaymentId}}/mock/success` | Khách A | — | HTTP 202 |
| 66 | Đơn CONFIRMED ⏱ | GET | `/orders/{{shipOrderId}}` | Khách A | — | HTTP 200; CONFIRMED |
| 67 | [Lỗi] Khách tự chuyển sang giao hàng | POST | `/orders/{{shipOrderId}}/ship` | Khách A | — | HTTP 403 |
| 68 | Nhân viên giao hàng | POST | `/orders/{{shipOrderId}}/ship` | Admin | — | HTTP 200; SHIPPING |
| 69 | [Lỗi] Khách hủy đơn đang giao | POST | `/orders/{{shipOrderId}}/cancel` | Khách A | `{}` | HTTP 409; code = ORDER_NOT_CANCELLABLE |
| 70 | Nhân viên hoàn tất | POST | `/orders/{{shipOrderId}}/complete` | Admin | — | HTTP 200; COMPLETED |
| 71 | Nhân viên xem đơn đã hoàn tất | GET | `/orders/manage?status=COMPLETED` | Admin | — | HTTP 200; Có đơn |

## 09 Kho

Xem còn hàng (công khai), nhập/điều chỉnh kho (INVENTORY_STAFF/ADMIN).

| # | Test case | Method | URL | Token | Body / Header | Mong đợi |
|---|---|---|---|---|---|---|
| 72 | Xem còn hàng (công khai) | GET | `/inventory/availability?skuIds=d0000000-0000-0000-0000-000000000041,{{newSkuId}}` | — | — | HTTP 200 |
| 73 | Nhập kho SKU mới tạo | POST | `/inventory/stocks/{{newSkuId}}/import` | Admin | `{"quantity":20,"reason":"Nhập hàng từ Postman"}` | HTTP 200; on_hand = 20 |
| 74 | Điều chỉnh giảm 2 (hàng lỗi) | POST | `/inventory/stocks/{{newSkuId}}/adjust` | Admin | `{"quantity":-2,"reason":"Hàng lỗi"}` | HTTP 200; on_hand = 18 |
| 75 | [Lỗi] Điều chỉnh làm tồn kho âm | POST | `/inventory/stocks/{{newSkuId}}/adjust` | Admin | `{"quantity":-1000,"reason":"Thử âm"}` | HTTP 422; code = INVALID_STOCK_ADJUSTMENT |
| 76 | [Lỗi] Khách xem kho nội bộ | GET | `/inventory/stocks` | Khách A | — | HTTP 403 |
| 77 | Admin xem danh sách giao dịch đã hoàn tiền | GET | `/payments?status=REFUNDED` | Admin | — | HTTP 200; Có giao dịch |

## 10 Bảo mật webhook

Gọi thẳng webhook như cổng thanh toán thật. CẦN điền biến mockWebhookSecret (= MOCK_WEBHOOK_SECRET trong .env). Script tự ký HMAC-SHA256 bằng CryptoJS có sẵn trong Postman.

| # | Test case | Method | URL | Token | Body / Header | Mong đợi |
|---|---|---|---|---|---|---|
| 78 | Mua ngay B2 x1 | POST | `/orders` | Khách A | Header `Idempotency-Key: {{idemKey}}`<br>`{"items":[{"skuId":"d0000000-0000-0000-0000-000000000041","quantity":1}],"shippingAddress":{"recipientName":"Nguyễn Văn Postman","phone":"0912345678","addressLine":"1 Lê Lợi","ward":"Bến Nghé","district":"Quận 1","province":"TP HCM"}}` | HTTP 201 |
| 79 | Lấy giao dịch ⏱ | GET | `/payments/orders/{{whOrderId}}` | Khách A | — | HTTP 200 |
| 80 | [Lỗi] Webhook không có chữ ký | POST | `/webhooks/mock` | — | `{"eventId":"no-sig","paymentId":"{{whPaymentId}}","status":"SUCCEEDED","amount":{{whAmount}},"timestamp":0}` | HTTP 401; code = INVALID_SIGNATURE |
| 81 | [Lỗi] Webhook cũ 1 giờ (replay) | POST | `/webhooks/mock` | — | Header `X-Mock-Signature: {{whSig}}`<br>`{{whBody}}` | HTTP 400; code = WEBHOOK_EXPIRED |
| 82 | [Lỗi] Sai số tiền | POST | `/webhooks/mock` | — | Header `X-Mock-Signature: {{whSig}}`<br>`{{whBody}}` | HTTP 400; code = AMOUNT_MISMATCH |
| 83 | Webhook hợp lệ → PROCESSED | POST | `/webhooks/mock` | — | Header `X-Mock-Signature: {{whSig}}`<br>`{{whBody}}` | HTTP 200; PROCESSED |
| 84 | Gửi lại y hệt (cùng eventId) → DUPLICATE | POST | `/webhooks/mock` | — | Header `X-Mock-Signature: {{whSig}}`<br>`{{whBody}}` | HTTP 200; DUPLICATE |
| 85 | Đơn CONFIRMED đúng 1 lần ⏱ | GET | `/orders/{{whOrderId}}` | Khách A | — | HTTP 200; CONFIRMED; Chỉ 1 lần chuyển CONFIRMED |

## 11 Nghiệp vụ bổ sung (SRS)

Quên mật khẩu, thu hồi phiên, tìm/lọc mở rộng, tìm đơn cho nhân viên, màn hình kho, hoàn tiền thủ công, quan sát Saga/DLQ. Dùng lại đơn đã giao ở thư mục 08 (shipOrderId/shipPaymentId) → chạy 08 trước. Đặt lại mật khẩu bằng token trong email: xem test tự động tests/e2e/test_group_a.mjs (đọc MailHog).

| # | Test case | Method | URL | Token | Body / Header | Mong đợi |
|---|---|---|---|---|---|---|
| 86 | Quên mật khẩu (email có thật) | POST | `/auth/forgot-password` | — | `{"email":"{{customerEmail}}"}` | HTTP 202 |
| 87 | Quên mật khẩu (email không tồn tại) → vẫn 202 | POST | `/auth/forgot-password` | — | `{"email":"khong-ton-tai@test.vn"}` | HTTP 202 |
| 88 | [Lỗi] Đặt lại mật khẩu bằng token sai | POST | `/auth/reset-password` | — | `{"token":"token-sai","newPassword":"MatKhauMoi9"}` | HTTP 400; code = INVALID_RESET_TOKEN |
| 89 | Khách B: đăng xuất mọi thiết bị | POST | `/users/me/sessions/revoke` | Khách B | — | HTTP 200; Thu hồi ≥ 1 phiên |
| 90 | [Lỗi] Khách B dùng lại access token cũ → bị chặn ngay | GET | `/users/me` | Khách B | — | HTTP 401; code = AUTHENTICATION_REQUIRED |
| 91 | [Lỗi] Khách thu hồi phiên người khác | POST | `/users/{{adminUserId}}/sessions/revoke` | Khách A | — | HTTP 403; code = ACCESS_DENIED |
| 92 | Tìm theo mã SKU | GET | `/catalog/products?q=X1-128` | — | — | HTTP 200; Ra điện thoại X1 |
| 93 | Tìm theo tên danh mục cha | GET | `/catalog/products?q=Thời trang` | — | — | HTTP 200; Có sản phẩm |
| 94 | Lọc thuộc tính màu Đen + còn hàng | GET | `/catalog/products?attr.color=Đen&inStock=true` | — | — | HTTP 200; Mọi sản phẩm đều còn hàng |
| 95 | Nhân viên tìm đơn theo email khách | GET | `/orders/manage?email={{customerEmail}}&status=COMPLETED` | Admin | — | HTTP 200; Có đơn đã giao |
| 96 | Reservation của đơn | GET | `/inventory/reservations?orderId={{shipOrderId}}` | Admin | — | HTTP 200; 1 dòng COMMITTED |
| 97 | Ledger biến động kho B2 | GET | `/inventory/movements?skuId=d0000000-0000-0000-0000-000000000041&size=10` | Admin | — | HTTP 200 |
| 98 | [Lỗi] Hoàn tiền thiếu Idempotency-Key | POST | `/payments/{{shipPaymentId}}/refunds` | Admin | `{"amount":100000,"reason":"Bồi thường"}` | HTTP 400; code = IDEMPOTENCY_KEY_REQUIRED |
| 99 | Tài chính hoàn một phần 100.000 | POST | `/payments/{{shipPaymentId}}/refunds` | Admin | Header `Idempotency-Key: {{refundKey}}`<br>`{"amount":100000,"reason":"Bồi thường giao chậm"}` | HTTP 201; SUCCEEDED |
| 100 | Gửi lại cùng key → trả kết quả cũ | POST | `/payments/{{shipPaymentId}}/refunds` | Admin | Header `Idempotency-Key: {{refundKey}}`<br>`{"amount":100000,"reason":"Bồi thường giao chậm"}` | HTTP 200; Idempotent-Replayed |
| 101 | [Lỗi] Hoàn vượt số đã thu | POST | `/payments/{{shipPaymentId}}/refunds` | Admin | Header `Idempotency-Key: {{tmpKey}}`<br>`{"amount":999999999,"reason":"Quá số"}` | HTTP 422; code = REFUND_EXCEEDS_PAID |
| 102 | Lịch sử hoàn tiền (khách xem) | GET | `/payments/{{shipPaymentId}}/refunds` | Khách A | — | HTTP 200; Có 1 lần hoàn |
| 103 | Đơn PARTIALLY_REFUNDED ⏱ | GET | `/orders/{{shipOrderId}}` | Khách A | — | HTTP 200; PARTIALLY_REFUNDED |
| 104 | Saga đang cần xử lý tay | GET | `/orders/ops/sagas?state=MANUAL_INTERVENTION` | Admin | — | HTTP 200 |
| 105 | Saga của đơn đã giao | GET | `/orders/ops/sagas?orderId={{shipOrderId}}` | Admin | — | HTTP 200; COMPLETED |
| 106 | DLQ của Order | GET | `/orders/ops/dlq` | Admin | — | HTTP 200 |
| 107 | DLQ của Payment | GET | `/payments/ops/dlq` | Admin | — | HTTP 200 |
| 108 | [Lỗi] Khách xem saga | GET | `/orders/ops/sagas` | Khách A | — | HTTP 403; code = ACCESS_DENIED |

## 12 Email thông báo (MailHog)

Kiểm tra email Notification đã gửi, đọc qua API của MailHog (http://localhost:8025 — không qua Gateway). Chạy SAU các thư mục 00–11 (cần đơn hàng, thanh toán, hủy, hoàn tiền, giao hàng, quên mật khẩu của khách A). Xem trực quan: mở http://localhost:8025.

| # | Test case | Method | URL | Token | Body / Header | Mong đợi |
|---|---|---|---|---|---|---|
| 109 | Hộp thư khách A: đủ các loại email ⏱ | GET | `{{mailhogUrl}}/api/v2/search?kind=to&query={{customerEmail}}&limit=100` | — | — | HTTP 200; Chào mừng khi đăng ký; Đã nhận đơn hàng; Đơn đã được xác nhận (thanh toán thành công); Đơn đã bị hủy; Hoàn tiền; Đang giao hàng; Đã giao thành công; Đặt lại mật khẩu có link chứa token; Không gửi trùng: mỗi đơn chỉ 1 email \ |
| 110 | Hộp thư khách B: chỉ có email của B | GET | `{{mailhogUrl}}/api/v2/search?kind=to&query={{otherEmail}}&limit=100` | — | — | HTTP 200; Có email chào mừng; Không nhận email đơn hàng của khách A |
| 111 | Email chưa đăng ký không nhận thư đặt lại mật khẩu | GET | `{{mailhogUrl}}/api/v2/search?kind=to&query=khong-ton-tai@test.vn&limit=10` | — | — | HTTP 200; 0 email (API vẫn trả 202 để không lộ email nào đã đăng ký) |

## Tài khoản & dữ liệu mẫu dùng trong test

| | Giá trị |
|---|---|
| Admin | `admin@omni.local` / `Admin@123` |
| Mật khẩu khách test | `Matkhau123` (biến `{{password}}`) |
| SKU tai nghe B2 (kho 1000, tối đa 5/đơn) | `d0000000-0000-0000-0000-000000000041` |
| SKU áo thun trắng M | `d0000000-0000-0000-0000-000000000011` |
| SKU điện thoại X1 (tối đa 2/đơn) | `d0000000-0000-0000-0000-000000000031` |
| SKU đồng hồ flash sale (kho 1 — UC-05) | `d0000000-0000-0000-0000-000000000101` |
| Danh mục Thời trang / Phụ kiện | `a0000000-0000-0000-0000-000000000001` / `a0000000-0000-0000-0000-000000000006` |
| Thương hiệu TechViet | `b0000000-0000-0000-0000-000000000002` |
