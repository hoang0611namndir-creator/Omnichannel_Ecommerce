# Hướng dẫn chuẩn bị và chạy dự án Omni E-commerce

> Áp dụng cho Windows + PowerShell. Mọi lệnh chạy trong thư mục gốc dự án
> `C:\Users\ADMIN\Desktop\Omnichannel_Ecommerce` (chạy ở thư mục khác sẽ lỗi "cannot find the file").

---

## A. Cài đặt một lần (máy mới)

### 1. Công cụ cần có
| Công cụ | Phiên bản | Dùng để | Kiểm tra |
|---|---|---|---|
| Java JDK | **21** | Build + chạy 6 service Spring Boot | `java -version` |
| Docker Desktop (WSL2) | mới | Chạy PostgreSQL, RabbitMQ, Redis, MinIO, MailHog | `docker --version` |
| Node.js | 18+ | Chạy test e2e (`tests/e2e/*.mjs`), Newman | `node -v` |
| Postman | mới | Test API bằng tay | – |
| Git | mới | Quản lý mã nguồn | `git --version` |
| cloudflared | mới | **Chỉ khi test VNPay thật** (nhận IPN) | `cloudflared --version` |

Không cần cài Maven — dự án có sẵn `mvnw.cmd`.
Máy cần khoảng **16 GB RAM** (6 service + hạ tầng).

### 2. Tạo file `.env`
```powershell
Copy-Item .env.example .env
```
Mở `.env` và điền các giá trị bí mật (KHÔNG commit file này):

| Biến | Ghi chú |
|---|---|
| `JWT_SECRET` | Chuỗi ngẫu nhiên ≥ 32 ký tự (bắt buộc — thiếu thì service không khởi động) |
| `MOCK_WEBHOOK_SECRET` | Chuỗi ngẫu nhiên ≥ 16 ký tự |
| `MINIO_ROOT_USER` / `MINIO_ROOT_PASSWORD` | Mặc định dev: `minio` / `minio123` |
| `PAYMENT_PROVIDER` | `MOCK` (mặc định, chạy test tự động) hoặc `VNPAY` |
| `VNPAY_TMN_CODE` / `VNPAY_HASH_SECRET` | Chỉ cần khi `PAYMENT_PROVIDER=VNPAY` (lấy trong email đăng ký VNPay sandbox) |
| `POSTGRES_HOST_PORT` | `5433` nếu máy đã cài PostgreSQL trên Windows (chiếm cổng 5432) |
| `JWT_ACCESS_TTL` | Thời gian sống access token, mặc định `15m` (dev có thể để `1h`) |

Sinh chuỗi ngẫu nhiên nhanh:
```powershell
[Convert]::ToBase64String((1..48 | ForEach-Object { Get-Random -Maximum 256 }))
```

### 3. Build lần đầu
```powershell
.\mvnw.cmd clean package -DskipTests
```
Lần đầu tải thư viện mất vài phút. Kết quả: mỗi service có file `services/<service>/target/<service>-0.1.0.jar`.

### 4. Import Postman (nếu test bằng Postman)
Postman → **Import** → kéo 2 file trong `tests/postman/`:
`Omni.postman_collection.json` và `Omni-local.postman_environment.json`.
Chọn environment **Omni Local** (góc trên phải), điền biến `mockWebhookSecret` = `MOCK_WEBHOOK_SECRET` trong `.env`.

---

## B. Mỗi lần chạy

### 1. Mở Docker Desktop
Đợi biểu tượng Docker báo *Engine running*.

### 2. Bật hạ tầng + 6 service
```powershell
.\scripts\start-services.ps1
```
Script tự làm:
1. `docker compose -f docker-compose.infra.yml up -d` — bật PostgreSQL, RabbitMQ, Redis, MinIO, MailHog.
2. Nạp biến từ `.env`.
3. Tắt các service cũ còn chạy, bật 6 service (`java -jar ... -Xmx320m`), log ghi vào thư mục `logs/`.
4. Chờ tới khi cả 6 service báo **UP**.

Sau khi **sửa code** thì dùng:
```powershell
.\scripts\start-services.ps1 -Build
```
Chỉ **sửa `.env`** thì chạy lại lệnh không có `-Build`.

### 3. Kiểm tra mọi thứ đã sẵn sàng
| Kiểm tra | Cách | Kết quả đúng |
|---|---|---|
| 6 service | Cuối output của script | `8080 … 8085 : UP` |
| Hạ tầng | `docker compose -f docker-compose.infra.yml ps` | Tất cả `healthy`, `minio-init` **exited (0)** |
| Gateway | Mở `http://localhost:8080/api/v1/catalog/products` | Danh sách sản phẩm JSON |
| RabbitMQ | `http://localhost:15672` (`omni` / `omni_pw`) → tab Queues | 4 queue chính, mỗi queue 1 consumer |
| Email | `http://localhost:8025` (MailHog) | Giao diện hộp thư |

**Lưu ý:** phải bật **notification-service ít nhất 1 lần** trước khi đặt hàng, nếu không queue thông báo chưa tồn tại → email phát ra lúc đó bị mất. Script bật cả 6 nên không cần lo.

### 4. (Chỉ khi test VNPay thật) mở đường hầm cho IPN
1. `.env` đặt `PAYMENT_PROVIDER=VNPAY`, chạy lại `.\scripts\start-services.ps1`.
2. Mở một cửa sổ PowerShell riêng, **để chạy suốt buổi**:
   ```powershell
   cloudflared tunnel --url http://localhost:8080
   ```
   Lấy URL dạng `https://xxxx.trycloudflare.com` trong log.
3. Vào `https://sandbox.vnpayment.vn/merchantv2/Account/TerminalEdit.htm` → **IPN Url** =
   `https://xxxx.trycloudflare.com/api/v1/webhooks/vnpay` → **Hoàn thành**.
4. Kiểm tra: mở `https://xxxx.trycloudflare.com/api/v1/webhooks/vnpay` → thấy `{"RspCode":"97",...}` là đường hầm thông.

Tắt cloudflared / khởi động lại máy → URL đổi → phải sửa lại IPN Url. Dùng xong nên tắt tunnel và đổi `.env` về `MOCK`.

---

## C. Chạy test

| Cách | Lệnh / thao tác | Yêu cầu |
|---|---|---|
| Postman bằng tay | Chạy thư mục **00 Chuẩn bị** trước, rồi 01 → 11 | `PAYMENT_PROVIDER=MOCK` cho thư mục 05–10 |
| Postman tự động (Newman) | `npx newman run tests/postman/Omni.postman_collection.json -e tests/postman/Omni-local.postman_environment.json --env-var mockWebhookSecret=<giá trị trong .env>` | MOCK |
| Đặt hàng + giỏ | `node tests/e2e/test_order.mjs` | – |
| Saga + webhook | `$env:MOCK_WEBHOOK_SECRET="<giá trị>"; node tests/e2e/test_saga.mjs` | MOCK |
| Nghiệp vụ bổ sung | `node tests/e2e/test_group_a.mjs` | MOCK |
| UC-05 chống oversell | `node tests/e2e/uc05.mjs 100` | Kho SKU flash sale đúng **1** |
| UC-07 Notification chết | `node tests/e2e/uc07.mjs phase1/2/3` | Xem `tests/e2e/README.md` |

Mẹo:
- Gateway giới hạn **10 lần đăng nhập/phút** → chạy nhiều bộ test liền nhau thì chờ ~1 phút giữa các bộ.
- Gặp **401** giữa chừng trong Postman → token hết hạn → gửi lại **00 → Đăng nhập khách A** (đừng chạy lại "Đăng ký").

---

## D. Tắt
```powershell
.\scripts\start-services.ps1 -Stop                    # tắt 6 service, hạ tầng vẫn chạy
docker compose -f docker-compose.infra.yml stop       # tắt hạ tầng, GIỮ dữ liệu
```
Xóa sạch dữ liệu để làm lại từ đầu (**không khôi phục được**):
```powershell
docker compose -f docker-compose.infra.yml down -v
```

---

## E. Lỗi hay gặp

| Triệu chứng | Nguyên nhân | Cách xử lý |
|---|---|---|
| "Docker Desktop chưa chạy" | Docker tắt | Mở Docker Desktop, đợi xong rồi chạy lại script |
| `password authentication failed for user "xxx_user"` | Nối nhầm PostgreSQL của Windows (5432) | Đặt `POSTGRES_HOST_PORT=5433` trong `.env` |
| Service không lên, log báo thiếu `JWT_SECRET` | `.env` thiếu biến | Điền `JWT_SECRET` (≥ 32 ký tự) |
| Build lỗi "file is being used" | Jar đang bị service giữ | Dùng `start-services.ps1 -Build` (tự tắt service trước) |
| Gọi `/mock/success` ra 404 `MOCK_DISABLED` | Đang ở chế độ VNPAY | Đổi `.env` về `MOCK`, chạy lại script |
| Thanh toán VNPay xong mà đơn vẫn `PENDING` | Tunnel tắt / IPN Url sai | Chạy lại cloudflared, cập nhật IPN Url |
| 429 `RATE_LIMIT_EXCEEDED` | Đăng nhập quá 10 lần/phút | Chờ 1 phút |
| 401 "Phiên đăng nhập đã bị thu hồi" | Đã đăng xuất / đổi mật khẩu / đổi vai trò | Đăng nhập lại |
| Mở trong IntelliJ báo đỏ hết import | Mở riêng thư mục service | Mở thư mục **gốc** (có `pom.xml` gốc) |
| Chạy service từ IntelliJ không đọc `.env` | IntelliJ không nạp `.env` | Thêm biến vào Run Configuration hoặc dùng script |

---

## F. Địa chỉ & tài khoản dev

| Thành phần | Địa chỉ | Tài khoản |
|---|---|---|
| API (qua Gateway) | `http://localhost:8080/api/v1` | Admin `admin@omni.local` / `Admin@123` |
| RabbitMQ UI | `http://localhost:15672` | `omni` / `omni_pw` |
| MailHog (email) | `http://localhost:8025` | – |
| MinIO console | `http://localhost:9001` | `minio` / `minio123` |
| PostgreSQL | `localhost:5433` | `postgres` / `admin`, hoặc user từng DB (`order_user` / `order_pw`…) |
| Redis | `localhost:6379` | – |
| Log service | thư mục `logs/` | – |
