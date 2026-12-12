# Bộ test chức năng bằng Postman

111 test case, chia 13 thư mục theo luồng nghiệp vụ. Mỗi request = 1 test case, có sẵn body mẫu, script tự lưu
token/id cho request sau, và phần **Tests** tự kiểm tra kết quả (hiện PASS/FAIL ở tab *Test Results*).

| File | Dùng để |
|---|---|
| `Omni.postman_collection.json` | Collection (các test case) — Import vào Postman |
| `Omni-local.postman_environment.json` | Environment "Omni Local" (baseUrl, token, id...) — Import vào Postman |
| `build-collection.mjs` | Sinh lại 2 file trên (`node tests/postman/build-collection.mjs`) nếu muốn khôi phục bộ chuẩn |
| `DANH_SACH_TEST_CASE.md` | Bảng 83 test case (method, URL, token, body, kết quả mong đợi) — sinh lại bằng `node tests/postman/build-test-list.mjs` |

## 1. Chuẩn bị (mỗi lần test)

```powershell
.\scripts\start-services.ps1          # bật Docker hạ tầng + 6 service, chờ tới khi UP
```
Lần đầu hoặc sau khi sửa code: `.\scripts\start-services.ps1 -Build`. Tắt: `.\scripts\start-services.ps1 -Stop`.

## 2. Import vào Postman (làm 1 lần)

1. Postman → **Import** → kéo thả 2 file `.json` ở thư mục này.
2. Góc trên bên phải, chọn environment **Omni Local**.
3. Mở **Environments → Omni Local**, điền `mockWebhookSecret` = giá trị `MOCK_WEBHOOK_SECRET` trong file `.env`
   (chỉ cần cho thư mục *10 Bảo mật webhook*). Biến này để kiểu *secret*, đừng export/chia sẻ environment có giá trị thật.

## 3. Chạy test

**Cách A — bấm từng test case:** mở thư mục theo thứ tự **00 → 10**, bấm từng request → **Send** → xem tab
*Test Results* (xanh = PASS). Thư mục sau dùng biến do thư mục trước lưu (token, orderId, paymentId...),
nên **luôn chạy 00 Chuẩn bị trước**.

**Cách B — chạy cả bộ:** chuột phải collection → **Run collection** → giữ nguyên thứ tự → **Run**.
Postman chạy lần lượt 83 case và báo bao nhiêu PASS/FAIL.

**Cách C — dòng lệnh (Newman):**
```bash
npx newman run tests/postman/Omni.postman_collection.json -e tests/postman/Omni-local.postman_environment.json --env-var mockWebhookSecret=<giá trị trong .env>
```

## 4. Các thư mục

| Thư mục | Nội dung |
|---|---|
| 00 Chuẩn bị | Đăng ký + đăng nhập khách A, khách B, admin → lưu token |
| 01 Tài khoản | Hồ sơ, địa chỉ, refresh token xoay vòng + phát hiện dùng lại, lỗi xác thực/phân quyền |
| 02 Sản phẩm | Danh mục, tìm kiếm, lọc; admin tạo sản phẩm → thêm SKU → xuất bản → đổi giá |
| 03 Giỏ hàng | Thêm/sửa/xóa, giá live, giới hạn số lượng |
| 04 Đặt hàng | Đặt từ giỏ, Idempotency-Key (gửi lại / trùng key khác nội dung), quyền xem đơn |
| 05 Thanh toán thành công | Saga: đơn → giao dịch → webhook → CONFIRMED |
| 06 Thanh toán thất bại | Bù trừ: hủy đơn + nhả kho |
| 07 Hủy & hoàn tiền | Hủy đơn đã trả → hoàn tiền tự động → REFUNDED |
| 08 Vận hành | Nhân viên giao hàng / hoàn tất; khách không hủy được đơn đang giao |
| 09 Kho | Xem còn hàng, nhập/điều chỉnh kho, chặn làm tồn âm |
| 10 Bảo mật webhook | Không chữ ký, replay, sai số tiền, hợp lệ, gửi trùng |
| 11 Nghiệp vụ bổ sung | Quên mật khẩu, thu hồi phiên, tìm/lọc mở rộng, tìm đơn cho nhân viên, kho, hoàn tiền thủ công, Saga/DLQ |
| 12 Email thông báo (MailHog) | Đọc hộp thư MailHog (`{{mailhogUrl}}`): đủ các loại email cho khách A, không gửi trùng, khách B không nhận nhầm, email chưa đăng ký không nhận thư đặt lại |

Request tên **"[Lỗi] ..."** là test case *mong đợi lỗi* — PASS khi hệ thống trả đúng mã HTTP + `code` lỗi.

## 5. Tự thêm test case trong Postman

1. Chuột phải thư mục → **Add request** (hoặc **Duplicate** một request giống, sửa lại cho nhanh).
2. URL dùng biến: `{{baseUrl}}/orders/{{orderId}}`.
3. **Authorization**: để *Inherit auth from parent* (dùng token khách A). Đổi sang *Bearer Token* = `{{adminToken}}`
   hoặc `{{otherToken}}` cho admin / khách B; *No Auth* cho API công khai.
4. **Body** → raw → JSON.
5. **Scripts → Pre-request** (chạy trước khi gửi), ví dụ sinh key mới:
   ```js
   pm.environment.set("idemKey", pm.variables.replaceIn("{{$guid}}"));
   ```
   Chờ event chạy qua RabbitMQ: `setTimeout(() => {}, 2000);`
6. **Scripts → Post-response** (kiểm tra kết quả + lưu biến):
   ```js
   pm.test("HTTP 201", () => pm.response.to.have.status(201));
   pm.test("Đơn PENDING", () => pm.expect(pm.response.json().status).to.eql("PENDING"));
   pm.environment.set("orderId", pm.response.json().id);
   ```
7. **Save** (Ctrl+S). Muốn chia sẻ cho nhóm: chuột phải collection → **Export** → ghi đè file trong thư mục này rồi commit.

## 6. Lưu ý

- Mỗi lần chạy tạo tài khoản + đơn hàng mới trong DB dev (email `pm…@test.vn`).
- Gateway giới hạn đăng nhập 10 lần/phút/IP. Chạy cả bộ dùng ~5 lần đăng nhập; chạy lại liên tục nhiều lần có thể
  gặp 429 → chờ 1 phút.
- Access token hết hạn sau 15 phút → chạy lại thư mục 00.
- Request có `setTimeout` (chờ 1–3 s) là chỗ đợi event đi qua RabbitMQ (giao dịch được tạo / đơn được xác nhận
  bất đồng bộ). Máy chậm mà FAIL ở các bước "Kiểm tra..." thì tăng thời gian chờ.
