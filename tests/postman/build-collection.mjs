// Sinh Postman Collection + Environment cho Omni.
// Chạy: node tests/postman/build-collection.mjs  → ghi Omni.postman_collection.json, Omni-local.postman_environment.json
// Có thể sửa trực tiếp trong Postman sau khi import; file này chỉ để tạo lại bộ chuẩn.
import { writeFileSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';

const OUT = dirname(fileURLToPath(import.meta.url));
const SKU = {
  B2: 'd0000000-0000-0000-0000-000000000041',      // Tai nghe B2, kho 1000, tối đa 5/đơn
  X1: 'd0000000-0000-0000-0000-000000000031',      // Điện thoại X1, tối đa 2/đơn
  AO: 'd0000000-0000-0000-0000-000000000011',
};
const ADDRESS = { recipientName: 'Nguyễn Văn Postman', phone: '0912345678', addressLine: '1 Lê Lợi',
  ward: 'Bến Nghé', district: 'Quận 1', province: 'TP HCM' };

// ---------------------------------------------------------------- helpers
/** Script chờ ms mili-giây (Postman đợi timer chạy xong mới gửi request). */
const wait = (ms) => [`// Chờ ${ms} ms cho event chạy qua RabbitMQ`, `setTimeout(() => {}, ${ms});`];
const newKey = (v = 'idemKey') => [`pm.environment.set("${v}", pm.variables.replaceIn("{{$guid}}"));`];
const save = (v, expr) => [`pm.environment.set("${v}", ${expr});`];
const expectCode = (code) => [`pm.test("code = ${code}", () => pm.expect(pm.response.json().code).to.eql("${code}"));`];
const expectField = (label, expr, value) =>
  [`pm.test("${label}", () => pm.expect(${expr}).to.eql(${JSON.stringify(value)}));`];

/**
 * Tạo 1 test case.
 * auth: 'customer' (mặc định, kế thừa {{token}}), 'admin', 'other', 'none'
 */
function tc(name, method, path, { auth = 'customer', body, rawBody, headers = {}, status = 200, pre = [], tests = [], desc } = {}) {
  const request = {
    method,
    header: [
      ...(body !== undefined || rawBody !== undefined ? [{ key: 'Content-Type', value: 'application/json' }] : []),
      ...Object.entries(headers).map(([key, value]) => ({ key, value })),
    ],
    url: path.startsWith("{{") ? path : `{{baseUrl}}${path}`, // "{{mailhogUrl}}/..." gọi thẳng MailHog
  };
  if (desc) request.description = desc;
  if (body !== undefined || rawBody !== undefined) {
    request.body = { mode: 'raw', raw: rawBody ?? JSON.stringify(body, null, 2), options: { raw: { language: 'json' } } };
  }
  if (auth === 'none') request.auth = { type: 'noauth' };
  if (auth === 'admin' || auth === 'other') {
    request.auth = { type: 'bearer', bearer: [{ key: 'token', value: auth === 'admin' ? '{{adminToken}}' : '{{otherToken}}', type: 'string' }] };
  }
  const event = [];
  if (pre.length) event.push({ listen: 'prerequest', script: { type: 'text/javascript', exec: pre } });
  event.push({ listen: 'test', script: { type: 'text/javascript', exec: [
    `pm.test("HTTP ${status}", () => pm.response.to.have.status(${status}));`, ...tests] } });
  return { name, event, request };
}
const folder = (name, description, item) => ({ name, description, item });

/** Script đọc hộp thư MailHog: giải mã tiêu đề (=?UTF-8?B|Q?...?=) và nội dung (base64 / quoted-printable). */
// String.raw: giữ nguyên dấu \ trong regex khi chép sang script Postman
const MAIL_PARSE = String.raw`const qp = (s) => decodeURIComponent(s.replace(/%/g, "%25").replace(/=([0-9A-F]{2})/gi, "%$1"));
const word = (s) => (s || "").replace(/\?=\s+=\?/g, "?==?").replace(/=\?UTF-8\?([BQ])\?([^?]*)\?=/gi,
  (_, e, t) => e.toUpperCase() === "B" ? CryptoJS.enc.Base64.parse(t).toString(CryptoJS.enc.Utf8) : qp(t.replace(/_/g, " ")));
const mails = pm.response.json().items.map((m) => {
  const h = m.Content.Headers; const enc = ((h["Content-Transfer-Encoding"] || [""])[0] || "").toLowerCase();
  let body = m.Content.Body;
  if (enc === "base64") body = CryptoJS.enc.Base64.parse(body.replace(/\s/g, "")).toString(CryptoJS.enc.Utf8);
  else if (enc === "quoted-printable") body = qp(body.replace(/=\r?\n/g, ""));
  return { subject: word((h.Subject || [""])[0]), body };
});
const has = (part) => mails.some((m) => m.subject.includes(part));
console.log("Email nhận được:", mails.map((m) => m.subject));`.split('\n');

// ---------------------------------------------------------------- test cases
const items = [
  folder('00 Chuẩn bị (chạy đầu tiên)', 'Tạo khách A, khách B và đăng nhập admin. Lưu token vào environment.', [
    tc('Đăng ký khách A', 'POST', '/auth/register', {
      auth: 'none', status: 201,
      pre: [`pm.environment.set("customerEmail", "pm" + Date.now() + "@test.vn");`],
      rawBody: JSON.stringify({ email: '{{customerEmail}}', password: '{{password}}', fullName: 'Khách A Postman', phone: '' }, null, 2)
        .replace('"phone": ""', '"phone": null'),
      tests: [...expectField('Tự gán vai trò CUSTOMER', 'pm.response.json().roles', ['CUSTOMER'])],
    }),
    tc('Đăng nhập khách A', 'POST', '/auth/login', {
      auth: 'none',
      rawBody: '{\n  "email": "{{customerEmail}}",\n  "password": "{{password}}"\n}',
      tests: [...save('token', 'pm.response.json().accessToken'), ...save('refreshToken', 'pm.response.json().refreshToken'),
        `pm.test("Có accessToken", () => pm.expect(pm.response.json().accessToken).to.be.a("string"));`],
    }),
    tc('Đăng ký + đăng nhập khách B', 'POST', '/auth/register', {
      auth: 'none', status: 201,
      pre: [`pm.environment.set("otherEmail", "pmb" + Date.now() + "@test.vn");`],
      rawBody: '{\n  "email": "{{otherEmail}}",\n  "password": "{{password}}",\n  "fullName": "Khách B Postman"\n}',
      tests: [
        '// Đăng nhập luôn khách B, lưu otherToken',
        'pm.sendRequest({ url: pm.environment.get("baseUrl") + "/auth/login", method: "POST",',
        '  header: { "Content-Type": "application/json" },',
        '  body: { mode: "raw", raw: JSON.stringify({ email: pm.environment.get("otherEmail"), password: pm.environment.get("password") }) }',
        '}, (err, res) => pm.environment.set("otherToken", res.json().accessToken));',
      ],
    }),
    tc('Đăng nhập admin', 'POST', '/auth/login', {
      auth: 'none',
      body: { email: 'admin@omni.local', password: 'Admin@123' },
      tests: [...save('adminToken', 'pm.response.json().accessToken'), ...save('adminUserId', 'pm.response.json().user.id'),
        `pm.test("Có vai trò ADMIN", () => pm.expect(pm.response.json().user.roles).to.include("ADMIN"));`],
    }),
  ]),

  folder('01 Tài khoản (Identity)', 'Hồ sơ, sổ địa chỉ, refresh token, các lỗi xác thực / phân quyền.', [
    tc('Xem hồ sơ của tôi', 'GET', '/users/me', {
      tests: [`pm.test("Đúng email", () => pm.expect(pm.response.json().email).to.eql(pm.environment.get("customerEmail")));`],
    }),
    tc('Sửa hồ sơ', 'PATCH', '/users/me', {
      body: { fullName: 'Khách A Đã Sửa' },
      tests: expectField('Tên mới', 'pm.response.json().fullName', 'Khách A Đã Sửa'),
    }),
    tc('Thêm địa chỉ (tự thành mặc định)', 'POST', '/users/me/addresses', {
      status: 201, body: ADDRESS,
      tests: [...save('addressId', 'pm.response.json().id'), ...expectField('Là địa chỉ mặc định', 'pm.response.json().isDefault', true)],
    }),
    tc('Danh sách địa chỉ', 'GET', '/users/me/addresses', {
      tests: [`pm.test("Có ít nhất 1 địa chỉ", () => pm.expect(pm.response.json().length).to.be.above(0));`],
    }),
    tc('Refresh token (xoay vòng)', 'POST', '/auth/refresh', {
      auth: 'none',
      rawBody: '{\n  "refreshToken": "{{refreshToken}}"\n}',
      tests: [`pm.environment.set("oldRefreshToken", pm.environment.get("refreshToken"));`,
        ...save('token', 'pm.response.json().accessToken'), ...save('refreshToken', 'pm.response.json().refreshToken')],
    }),
    tc('[Lỗi] Dùng lại refresh token cũ → thu hồi cả phiên', 'POST', '/auth/refresh', {
      auth: 'none', status: 401,
      rawBody: '{\n  "refreshToken": "{{oldRefreshToken}}"\n}',
      tests: expectCode('REFRESH_TOKEN_REUSED'),
      desc: 'Hệ thống coi là token bị đánh cắp: thu hồi mọi refresh token VÀ chặn ngay access token đang dùng (danh sách chặn Redis).',
    }),
    tc('[Lỗi] Access token đang dùng cũng bị chặn ngay', 'GET', '/users/me', {
      status: 401, tests: expectCode('AUTHENTICATION_REQUIRED'),
    }),
    tc('Đăng nhập lại khách A (lấy token mới)', 'POST', '/auth/login', {
      auth: 'none',
      rawBody: '{\n  "email": "{{customerEmail}}",\n  "password": "{{password}}"\n}',
      tests: [...save('token', 'pm.response.json().accessToken'), ...save('refreshToken', 'pm.response.json().refreshToken')],
    }),
    tc('[Lỗi] Đăng ký trùng email', 'POST', '/auth/register', {
      auth: 'none', status: 409,
      rawBody: '{\n  "email": "{{customerEmail}}",\n  "password": "{{password}}",\n  "fullName": "Trùng"\n}',
      tests: expectCode('EMAIL_ALREADY_EXISTS'),
    }),
    tc('[Lỗi] Dữ liệu đăng ký sai', 'POST', '/auth/register', {
      auth: 'none', status: 400, body: { email: 'khong-phai-email', password: '123', fullName: '' },
      tests: [...expectCode('VALIDATION_ERROR'),
        `pm.test("Báo lỗi từng trường", () => pm.expect(pm.response.json().details.length).to.be.at.least(3));`],
    }),
    tc('[Lỗi] Sai mật khẩu', 'POST', '/auth/login', {
      auth: 'none', status: 401,
      rawBody: '{\n  "email": "{{customerEmail}}",\n  "password": "SaiMatKhau1"\n}',
      tests: expectCode('INVALID_CREDENTIALS'),
    }),
    tc('[Lỗi] Không có token', 'GET', '/users/me', { auth: 'none', status: 401, tests: expectCode('AUTHENTICATION_REQUIRED') }),
    tc('[Lỗi] Khách gọi API admin', 'GET', '/users', { status: 403, tests: expectCode('ACCESS_DENIED') }),
    tc('Admin tìm user', 'GET', '/users?q={{customerEmail}}', {
      auth: 'admin',
      tests: [`pm.test("Tìm thấy khách A", () => pm.expect(pm.response.json().totalItems).to.eql(1));`],
    }),
  ]),

  folder('02 Sản phẩm (Catalog)', 'API công khai + quản trị sản phẩm/SKU.', [
    tc('Cây danh mục', 'GET', '/catalog/categories', {
      auth: 'none', tests: [`pm.test("Có danh mục gốc", () => pm.expect(pm.response.json().length).to.be.above(0));`],
    }),
    tc('Thương hiệu', 'GET', '/catalog/brands', { auth: 'none' }),
    tc('Danh sách sản phẩm (giá tăng dần)', 'GET', '/catalog/products?sort=PRICE_ASC&size=5', {
      auth: 'none',
      tests: ['const items = pm.response.json().items;',
        `pm.test("Sắp xếp đúng", () => pm.expect(items[0].minPrice <= items[items.length - 1].minPrice).to.be.true);`],
    }),
    tc('Tìm "tai nghe"', 'GET', '/catalog/products?q=tai nghe', {
      auth: 'none', tests: [`pm.test("Ra tai nghe B2", () => pm.expect(pm.response.json().items[0].name).to.include("Tai nghe"));`],
    }),
    tc('Lọc danh mục Thời trang (gồm danh mục con)', 'GET', '/catalog/products?categoryId=a0000000-0000-0000-0000-000000000001', {
      auth: 'none', tests: [`pm.test("Có cả áo và quần", () => pm.expect(pm.response.json().totalItems).to.be.at.least(2));`],
    }),
    tc('Chi tiết theo slug', 'GET', '/catalog/products/ao-thun-cotton-nam', {
      auth: 'none', tests: [`pm.test("Có SKU", () => pm.expect(pm.response.json().skus.length).to.be.above(0));`],
    }),
    tc('Tra nhiều SKU (dùng cho Order)', 'GET', `/catalog/skus?ids=${SKU.AO},${SKU.B2}`, {
      auth: 'none', tests: [`pm.test("Trả 2 SKU", () => pm.expect(pm.response.json().length).to.eql(2));`],
    }),
    tc('[Lỗi] Tham số sai kiểu', 'GET', '/catalog/products?categoryId=abc', { auth: 'none', status: 400, tests: expectCode('VALIDATION_ERROR') }),
    tc('[Lỗi] Khách gọi API quản trị catalog', 'GET', '/catalog/admin/products', { status: 403 }),
    tc('Admin tạo sản phẩm (DRAFT)', 'POST', '/catalog/admin/products', {
      auth: 'admin', status: 201,
      body: { name: 'Sạc nhanh Postman 65W', description: 'Tạo từ Postman', categoryId: 'a0000000-0000-0000-0000-000000000006',
        brandId: 'b0000000-0000-0000-0000-000000000002' },
      tests: [...save('productId', 'pm.response.json().id'), ...save('productSlug', 'pm.response.json().slug'),
        ...expectField('Trạng thái DRAFT', 'pm.response.json().status', 'DRAFT')],
    }),
    tc('[Lỗi] Xuất bản khi chưa có SKU', 'POST', '/catalog/admin/products/{{productId}}/publish', {
      auth: 'admin', status: 422, tests: expectCode('PRODUCT_NOT_PUBLISHABLE'),
    }),
    tc('Admin thêm SKU', 'POST', '/catalog/admin/products/{{productId}}/skus', {
      auth: 'admin', status: 201,
      pre: [`pm.environment.set("newSkuCode", "pm-sac-" + Date.now());`],
      rawBody: '{\n  "skuCode": "{{newSkuCode}}",\n  "attributes": { "power": "65W" },\n  "price": 350000,\n  "maxOrderQty": 3\n}',
      tests: [...save('newSkuId', 'pm.response.json().id'),
        `pm.test("Mã SKU tự viết hoa", () => pm.expect(pm.response.json().skuCode).to.eql(pm.environment.get("newSkuCode").toUpperCase()));`],
    }),
    tc('Admin xuất bản', 'POST', '/catalog/admin/products/{{productId}}/publish', {
      auth: 'admin', tests: expectField('PUBLISHED', 'pm.response.json().status', 'PUBLISHED'),
    }),
    tc('Admin đổi giá SKU', 'PATCH', '/catalog/admin/skus/{{newSkuId}}', {
      auth: 'admin', body: { price: 299000 }, tests: expectField('Giá mới', 'pm.response.json().price', 299000),
    }),
    tc('Khách xem sản phẩm vừa xuất bản', 'GET', '/catalog/products/{{productSlug}}', {
      auth: 'none', tests: expectField('Giá thấp nhất = giá mới', 'pm.response.json().minPrice', 299000),
    }),
  ]),

  folder('03 Giỏ hàng', 'Giỏ không lưu giá: mỗi lần xem lấy giá + tồn mới từ Catalog/kho.', [
    tc('Thêm tai nghe B2 x2', 'PUT', '/cart/items', { body: { skuId: SKU.B2, quantity: 2 } }),
    tc('Thêm áo thun x1', 'PUT', '/cart/items', {
      body: { skuId: SKU.AO, quantity: 1 },
      tests: expectField('Tạm tính = 2×890k + 199k', 'pm.response.json().subtotal', 2 * 890000 + 199000),
    }),
    tc('Bỏ áo khỏi giỏ', 'DELETE', `/cart/items/${SKU.AO}`, {
      tests: expectField('Còn 1 dòng', 'pm.response.json().items.length', 1),
    }),
    tc('Xem giỏ', 'GET', '/cart', { tests: expectField('Sẵn sàng thanh toán', 'pm.response.json().checkoutReady', true) }),
    tc('[Lỗi] Vượt giới hạn mỗi đơn (B2 tối đa 5)', 'PUT', '/cart/items', {
      status: 422, body: { skuId: SKU.B2, quantity: 6 }, tests: expectCode('QUANTITY_EXCEEDS_LIMIT'),
    }),
  ]),

  folder('04 Đặt hàng + Idempotency', 'Đặt từ giỏ, gửi lại cùng Idempotency-Key, phân quyền xem đơn.', [
    tc('[Lỗi] Thiếu Idempotency-Key', 'POST', '/orders', {
      status: 400, body: { shippingAddress: ADDRESS }, tests: expectCode('IDEMPOTENCY_KEY_REQUIRED'),
    }),
    tc('Đặt hàng từ giỏ', 'POST', '/orders', {
      status: 201, pre: newKey(), headers: { 'Idempotency-Key': '{{idemKey}}' },
      body: { shippingAddress: ADDRESS, note: 'Giao giờ hành chính' },
      tests: [...save('orderId', 'pm.response.json().id'),
        ...expectField('PENDING', 'pm.response.json().status', 'PENDING'),
        ...expectField('Tổng tiền tính ở server', 'pm.response.json().grandTotal', 2 * 890000)],
    }),
    tc('Gửi lại cùng key + cùng nội dung → trả đơn cũ', 'POST', '/orders', {
      status: 200, headers: { 'Idempotency-Key': '{{idemKey}}' },
      body: { shippingAddress: ADDRESS, note: 'Giao giờ hành chính' },
      tests: [`pm.test("Cùng mã đơn", () => pm.expect(pm.response.json().id).to.eql(pm.environment.get("orderId")));`,
        `pm.test("Header Idempotent-Replayed", () => pm.expect(pm.response.headers.get("Idempotent-Replayed")).to.eql("true"));`],
    }),
    tc('[Lỗi] Cùng key, khác nội dung', 'POST', '/orders', {
      status: 409, headers: { 'Idempotency-Key': '{{idemKey}}' },
      body: { shippingAddress: ADDRESS, note: 'Ghi chú khác' }, tests: expectCode('IDEMPOTENCY_KEY_REUSED'),
    }),
    tc('Xem đơn vừa đặt', 'GET', '/orders/{{orderId}}', {
      tests: [`pm.test("Có lịch sử trạng thái", () => pm.expect(pm.response.json().history.length).to.be.above(0));`],
    }),
    tc('Danh sách đơn của tôi', 'GET', '/orders', {
      tests: [`pm.test("Có đơn", () => pm.expect(pm.response.json().totalItems).to.be.above(0));`],
    }),
    tc('[Lỗi] Khách B xem đơn của A', 'GET', '/orders/{{orderId}}', { auth: 'other', status: 404, tests: expectCode('ORDER_NOT_FOUND') }),
    tc('[Lỗi] Mua quá giới hạn (X1 tối đa 2)', 'POST', '/orders', {
      status: 422, pre: newKey('tmpKey'), headers: { 'Idempotency-Key': '{{tmpKey}}' },
      body: { items: [{ skuId: SKU.X1, quantity: 3 }], shippingAddress: ADDRESS }, tests: expectCode('QUANTITY_EXCEEDS_LIMIT'),
    }),
  ]),

  folder('05 Thanh toán thành công (Saga)', 'order.created → Payment tạo giao dịch → khách trả tiền → webhook → payment.succeeded → đơn CONFIRMED.', [
    tc('Lấy giao dịch của đơn', 'GET', '/payments/orders/{{orderId}}', {
      pre: wait(1000),
      tests: [...save('paymentId', 'pm.response.json().id'), ...expectField('PENDING', 'pm.response.json().status', 'PENDING')],
    }),
    tc('Khách bấm "Thành công" trên cổng giả', 'POST', '/payments/{{paymentId}}/mock/success', { status: 202 }),
    tc('Kiểm tra đơn đã CONFIRMED', 'GET', '/orders/{{orderId}}', {
      pre: wait(3000),
      tests: [...expectField('Đơn CONFIRMED', 'pm.response.json().status', 'CONFIRMED'),
        ...expectField('Đã thanh toán', 'pm.response.json().paymentStatus', 'SUCCEEDED')],
    }),
    tc('Xem giao dịch (có bước WEBHOOK)', 'GET', '/payments/{{paymentId}}', {
      tests: [...expectField('SUCCEEDED', 'pm.response.json().status', 'SUCCEEDED'),
        `pm.test("Lịch sử có WEBHOOK", () => pm.expect(pm.response.json().history.map(h => h.source)).to.include("WEBHOOK"));`],
    }),
    tc('[Lỗi] Khách B xem giao dịch của A', 'GET', '/payments/{{paymentId}}', { auth: 'other', status: 404 }),
  ]),

  folder('06 Thanh toán thất bại → bù trừ', 'payment.failed → đơn CANCELLED + nhả kho.', [
    tc('Ghi nhận tồn kho B2 trước', 'GET', `/inventory/availability?skuIds=${SKU.B2}`, {
      auth: 'none', tests: save('b2Before', 'pm.response.json()[0].available'),
    }),
    tc('Mua ngay B2 x1', 'POST', '/orders', {
      status: 201, pre: newKey(), headers: { 'Idempotency-Key': '{{idemKey}}' },
      body: { items: [{ skuId: SKU.B2, quantity: 1 }], shippingAddress: ADDRESS },
      tests: save('failOrderId', 'pm.response.json().id'),
    }),
    tc('Lấy giao dịch', 'GET', '/payments/orders/{{failOrderId}}', { pre: wait(1000), tests: save('failPaymentId', 'pm.response.json().id') }),
    tc('Khách bấm "Thất bại"', 'POST', '/payments/{{failPaymentId}}/mock/fail', { status: 202 }),
    tc('Kiểm tra đơn bị hủy', 'GET', '/orders/{{failOrderId}}', {
      pre: wait(3000),
      tests: [...expectField('CANCELLED', 'pm.response.json().status', 'CANCELLED'),
        ...expectField('Thanh toán FAILED', 'pm.response.json().paymentStatus', 'FAILED')],
    }),
    tc('Kho đã được nhả lại', 'GET', `/inventory/availability?skuIds=${SKU.B2}`, {
      auth: 'none',
      tests: [`pm.test("Tồn kho như trước", () => pm.expect(pm.response.json()[0].available).to.eql(Number(pm.environment.get("b2Before"))));`],
    }),
    tc('[Lỗi] Thanh toán lại giao dịch đã FAILED', 'POST', '/payments/{{failPaymentId}}/mock/success', {
      status: 409, tests: expectCode('PAYMENT_NOT_PENDING'),
    }),
  ]),

  folder('07 Hủy đơn đã thanh toán → hoàn tiền', 'Hủy đơn CONFIRMED (của folder 05) → trả kho + order.cancelled{refundRequired} → Payment hoàn tiền → refund.completed.', [
    tc('Hủy đơn đã thanh toán', 'POST', '/orders/{{orderId}}/cancel', {
      body: { reason: 'Đổi ý sau khi trả tiền' },
      tests: [...expectField('CANCELLED', 'pm.response.json().status', 'CANCELLED'),
        ...expectField('Chờ hoàn tiền', 'pm.response.json().paymentStatus', 'REFUND_PENDING')],
    }),
    tc('Kiểm tra đã hoàn tiền', 'GET', '/orders/{{orderId}}', {
      pre: wait(3000), tests: expectField('REFUNDED', 'pm.response.json().paymentStatus', 'REFUNDED'),
    }),
    tc('Giao dịch REFUNDED', 'GET', '/payments/{{paymentId}}', {
      tests: [...expectField('REFUNDED', 'pm.response.json().status', 'REFUNDED'),
        `pm.test("Hoàn đủ tiền", () => pm.expect(pm.response.json().refundedAmount).to.eql(pm.response.json().amount));`],
    }),
    tc('Hủy lần 2 → idempotent, trả kết quả cũ', 'POST', '/orders/{{orderId}}/cancel', { body: {},
      tests: [...expectField('Vẫn CANCELLED', 'pm.response.json().status', 'CANCELLED'),
        `pm.test("Không hoàn tiền lần 2", () => pm.expect(pm.response.json().paymentStatus).to.eql("REFUNDED"));`] }),
  ]),

  folder('08 Vận hành đơn (nhân viên)', 'Đặt + thanh toán → admin giao hàng → hoàn tất. Khách không hủy được đơn đang giao.', [
    tc('Mua ngay B2 x1', 'POST', '/orders', {
      status: 201, pre: newKey(), headers: { 'Idempotency-Key': '{{idemKey}}' },
      body: { items: [{ skuId: SKU.B2, quantity: 1 }], shippingAddress: ADDRESS }, tests: save('shipOrderId', 'pm.response.json().id'),
    }),
    tc('Lấy giao dịch', 'GET', '/payments/orders/{{shipOrderId}}', { pre: wait(1000), tests: save('shipPaymentId', 'pm.response.json().id') }),
    tc('Thanh toán thành công', 'POST', '/payments/{{shipPaymentId}}/mock/success', { status: 202 }),
    tc('Đơn CONFIRMED', 'GET', '/orders/{{shipOrderId}}', { pre: wait(3000), tests: expectField('CONFIRMED', 'pm.response.json().status', 'CONFIRMED') }),
    tc('[Lỗi] Khách tự chuyển sang giao hàng', 'POST', '/orders/{{shipOrderId}}/ship', { status: 403 }),
    tc('Nhân viên giao hàng', 'POST', '/orders/{{shipOrderId}}/ship', { auth: 'admin', tests: expectField('SHIPPING', 'pm.response.json().status', 'SHIPPING') }),
    tc('[Lỗi] Khách hủy đơn đang giao', 'POST', '/orders/{{shipOrderId}}/cancel', { status: 409, body: {}, tests: expectCode('ORDER_NOT_CANCELLABLE') }),
    tc('Nhân viên hoàn tất', 'POST', '/orders/{{shipOrderId}}/complete', { auth: 'admin', tests: expectField('COMPLETED', 'pm.response.json().status', 'COMPLETED') }),
    tc('Nhân viên xem đơn đã hoàn tất', 'GET', '/orders/manage?status=COMPLETED', {
      auth: 'admin', tests: [`pm.test("Có đơn", () => pm.expect(pm.response.json().totalItems).to.be.above(0));`],
    }),
  ]),

  folder('09 Kho', 'Xem còn hàng (công khai), nhập/điều chỉnh kho (INVENTORY_STAFF/ADMIN).', [
    tc('Xem còn hàng (công khai)', 'GET', `/inventory/availability?skuIds=${SKU.B2},{{newSkuId}}`, { auth: 'none' }),
    tc('Nhập kho SKU mới tạo', 'POST', '/inventory/stocks/{{newSkuId}}/import', {
      auth: 'admin', body: { quantity: 20, reason: 'Nhập hàng từ Postman' }, tests: expectField('on_hand = 20', 'pm.response.json().onHand', 20),
    }),
    tc('Điều chỉnh giảm 2 (hàng lỗi)', 'POST', '/inventory/stocks/{{newSkuId}}/adjust', {
      auth: 'admin', body: { quantity: -2, reason: 'Hàng lỗi' }, tests: expectField('on_hand = 18', 'pm.response.json().onHand', 18),
    }),
    tc('[Lỗi] Điều chỉnh làm tồn kho âm', 'POST', '/inventory/stocks/{{newSkuId}}/adjust', {
      auth: 'admin', status: 422, body: { quantity: -1000, reason: 'Thử âm' }, tests: expectCode('INVALID_STOCK_ADJUSTMENT'),
    }),
    tc('[Lỗi] Khách xem kho nội bộ', 'GET', '/inventory/stocks', { status: 403 }),
    tc('Admin xem danh sách giao dịch đã hoàn tiền', 'GET', '/payments?status=REFUNDED', {
      auth: 'admin', tests: [`pm.test("Có giao dịch", () => pm.expect(pm.response.json().totalItems).to.be.above(0));`],
    }),
  ]),

  folder('10 Bảo mật webhook', [
    'Gọi thẳng webhook như cổng thanh toán thật. CẦN điền biến mockWebhookSecret (= MOCK_WEBHOOK_SECRET trong .env).',
    'Script tự ký HMAC-SHA256 bằng CryptoJS có sẵn trong Postman.',
  ].join(' '), [
    tc('Mua ngay B2 x1', 'POST', '/orders', {
      status: 201, pre: newKey(), headers: { 'Idempotency-Key': '{{idemKey}}' },
      body: { items: [{ skuId: SKU.B2, quantity: 1 }], shippingAddress: ADDRESS },
      tests: [...save('whOrderId', 'pm.response.json().id'), ...save('whAmount', 'pm.response.json().grandTotal')],
    }),
    tc('Lấy giao dịch', 'GET', '/payments/orders/{{whOrderId}}', { pre: wait(1000), tests: save('whPaymentId', 'pm.response.json().id') }),
    tc('[Lỗi] Webhook không có chữ ký', 'POST', '/webhooks/mock', {
      auth: 'none', status: 401,
      rawBody: '{"eventId":"no-sig","paymentId":"{{whPaymentId}}","status":"SUCCEEDED","amount":{{whAmount}},"timestamp":0}',
      tests: expectCode('INVALID_SIGNATURE'),
    }),
    webhookCase('[Lỗi] Webhook cũ 1 giờ (replay)', { status: 400, ageSeconds: 3600, code: 'WEBHOOK_EXPIRED' }),
    webhookCase('[Lỗi] Sai số tiền', { status: 400, amountExpr: '1000', code: 'AMOUNT_MISMATCH' }),
    webhookCase('Webhook hợp lệ → PROCESSED', { status: 200, result: 'PROCESSED', saveForReplay: true }),
    tc('Gửi lại y hệt (cùng eventId) → DUPLICATE', 'POST', '/webhooks/mock', {
      auth: 'none', rawBody: '{{whBody}}', headers: { 'X-Mock-Signature': '{{whSig}}' },
      tests: expectField('DUPLICATE', 'pm.response.json().result', 'DUPLICATE'),
    }),
    tc('Đơn CONFIRMED đúng 1 lần', 'GET', '/orders/{{whOrderId}}', {
      pre: wait(3000),
      tests: [...expectField('CONFIRMED', 'pm.response.json().status', 'CONFIRMED'),
        `pm.test("Chỉ 1 lần chuyển CONFIRMED", () => pm.expect(pm.response.json().history.filter(h => h.toStatus === "CONFIRMED").length).to.eql(1));`],
    }),
  ]),

  folder('11 Nghiệp vụ bổ sung (SRS)', [
    'Quên mật khẩu, thu hồi phiên, tìm/lọc mở rộng, tìm đơn cho nhân viên, màn hình kho, hoàn tiền thủ công,',
    'quan sát Saga/DLQ. Dùng lại đơn đã giao ở thư mục 08 (shipOrderId/shipPaymentId) → chạy 08 trước.',
    'Đặt lại mật khẩu bằng token trong email: xem test tự động tests/e2e/test_group_a.mjs (đọc MailHog).',
  ].join(' '), [
    tc('Quên mật khẩu (email có thật)', 'POST', '/auth/forgot-password', {
      auth: 'none', status: 202, rawBody: '{\n  "email": "{{customerEmail}}"\n}',
      desc: 'Email chứa link đặt lại (30 phút, dùng 1 lần) — xem tại http://localhost:8025 (MailHog).',
    }),
    tc('Quên mật khẩu (email không tồn tại) → vẫn 202', 'POST', '/auth/forgot-password', {
      auth: 'none', status: 202, body: { email: 'khong-ton-tai@test.vn' },
    }),
    tc('[Lỗi] Đặt lại mật khẩu bằng token sai', 'POST', '/auth/reset-password', {
      auth: 'none', status: 400, body: { token: 'token-sai', newPassword: 'MatKhauMoi9' }, tests: expectCode('INVALID_RESET_TOKEN'),
    }),
    tc('Khách B: đăng xuất mọi thiết bị', 'POST', '/users/me/sessions/revoke', {
      auth: 'other', tests: [`pm.test("Thu hồi ≥ 1 phiên", () => pm.expect(pm.response.json().revokedSessions).to.be.at.least(1));`],
    }),
    tc('[Lỗi] Khách B dùng lại access token cũ → bị chặn ngay', 'GET', '/users/me', {
      auth: 'other', status: 401, tests: expectCode('AUTHENTICATION_REQUIRED'),
      desc: 'Gateway tra danh sách chặn trên Redis (revoked_before:<userId>) — không chờ token hết hạn.',
    }),
    tc('[Lỗi] Khách thu hồi phiên người khác', 'POST', '/users/{{adminUserId}}/sessions/revoke', {
      status: 403, tests: expectCode('ACCESS_DENIED'),
    }),
    tc('Tìm theo mã SKU', 'GET', '/catalog/products?q=X1-128', {
      auth: 'none', tests: [`pm.test("Ra điện thoại X1", () => pm.expect(pm.response.json().items.map(p => p.name).join()).to.include("X1"));`],
    }),
    tc('Tìm theo tên danh mục cha', 'GET', '/catalog/products?q=Thời trang', {
      auth: 'none', tests: [`pm.test("Có sản phẩm", () => pm.expect(pm.response.json().totalItems).to.be.above(0));`],
    }),
    tc('Lọc thuộc tính màu Đen + còn hàng', 'GET', '/catalog/products?attr.color=Đen&inStock=true', {
      auth: 'none', tests: [`pm.test("Mọi sản phẩm đều còn hàng", () => pm.expect(pm.response.json().items.every(p => p.inStock)).to.be.true);`],
    }),
    tc('Nhân viên tìm đơn theo email khách', 'GET', '/orders/manage?email={{customerEmail}}&status=COMPLETED', {
      auth: 'admin', tests: [`pm.test("Có đơn đã giao", () => pm.expect(pm.response.json().totalItems).to.be.above(0));`],
    }),
    tc('Reservation của đơn', 'GET', '/inventory/reservations?orderId={{shipOrderId}}', {
      auth: 'admin', tests: [`pm.test("1 dòng COMMITTED", () => pm.expect(pm.response.json().items[0].status).to.eql("COMMITTED"));`],
    }),
    tc('Ledger biến động kho B2', 'GET', `/inventory/movements?skuId=${SKU.B2}&size=10`, { auth: 'admin' }),
    tc('[Lỗi] Hoàn tiền thiếu Idempotency-Key', 'POST', '/payments/{{shipPaymentId}}/refunds', {
      auth: 'admin', status: 400, body: { amount: 100000, reason: 'Bồi thường' }, tests: expectCode('IDEMPOTENCY_KEY_REQUIRED'),
    }),
    tc('Tài chính hoàn một phần 100.000', 'POST', '/payments/{{shipPaymentId}}/refunds', {
      auth: 'admin', status: 201, pre: newKey('refundKey'), headers: { 'Idempotency-Key': '{{refundKey}}' },
      body: { amount: 100000, reason: 'Bồi thường giao chậm' },
      tests: expectField('SUCCEEDED', 'pm.response.json().status', 'SUCCEEDED'),
    }),
    tc('Gửi lại cùng key → trả kết quả cũ', 'POST', '/payments/{{shipPaymentId}}/refunds', {
      auth: 'admin', headers: { 'Idempotency-Key': '{{refundKey}}' }, body: { amount: 100000, reason: 'Bồi thường giao chậm' },
      tests: [`pm.test("Idempotent-Replayed", () => pm.expect(pm.response.headers.get("Idempotent-Replayed")).to.eql("true"));`],
    }),
    tc('[Lỗi] Hoàn vượt số đã thu', 'POST', '/payments/{{shipPaymentId}}/refunds', {
      auth: 'admin', status: 422, pre: newKey('tmpKey'), headers: { 'Idempotency-Key': '{{tmpKey}}' },
      body: { amount: 999999999, reason: 'Quá số' }, tests: expectCode('REFUND_EXCEEDS_PAID'),
    }),
    tc('Lịch sử hoàn tiền (khách xem)', 'GET', '/payments/{{shipPaymentId}}/refunds', {
      tests: [`pm.test("Có 1 lần hoàn", () => pm.expect(pm.response.json().length).to.eql(1));`],
    }),
    tc('Đơn PARTIALLY_REFUNDED', 'GET', '/orders/{{shipOrderId}}', {
      pre: wait(2000), tests: expectField('PARTIALLY_REFUNDED', 'pm.response.json().paymentStatus', 'PARTIALLY_REFUNDED'),
    }),
    tc('Saga đang cần xử lý tay', 'GET', '/orders/ops/sagas?state=MANUAL_INTERVENTION', { auth: 'admin' }),
    tc('Saga của đơn đã giao', 'GET', '/orders/ops/sagas?orderId={{shipOrderId}}', {
      auth: 'admin', tests: expectField('COMPLETED', 'pm.response.json().items[0].state', 'COMPLETED'),
    }),
    tc('DLQ của Order', 'GET', '/orders/ops/dlq', { auth: 'admin' }),
    tc('DLQ của Payment', 'GET', '/payments/ops/dlq', { auth: 'admin' }),
    tc('[Lỗi] Khách xem saga', 'GET', '/orders/ops/sagas', { status: 403, tests: expectCode('ACCESS_DENIED') }),
  ]),

  folder('12 Email thông báo (MailHog)', [
    'Kiểm tra email Notification đã gửi, đọc qua API của MailHog (http://localhost:8025 — không qua Gateway).',
    'Chạy SAU các thư mục 00–11 (cần đơn hàng, thanh toán, hủy, hoàn tiền, giao hàng, quên mật khẩu của khách A).',
    'Xem trực quan: mở http://localhost:8025.',
  ].join(' '), [
    tc('Hộp thư khách A: đủ các loại email', 'GET', '{{mailhogUrl}}/api/v2/search?kind=to&query={{customerEmail}}&limit=100', {
      auth: 'none', pre: wait(3000),
      tests: [...MAIL_PARSE,
        'pm.test("Chào mừng khi đăng ký", () => pm.expect(has("Chào mừng")).to.be.true);',
        'pm.test("Đã nhận đơn hàng", () => pm.expect(has("Đã nhận đơn hàng")).to.be.true);',
        'pm.test("Đơn đã được xác nhận (thanh toán thành công)", () => pm.expect(has("đã được xác nhận")).to.be.true);',
        'pm.test("Đơn đã bị hủy", () => pm.expect(has("đã bị hủy")).to.be.true);',
        'pm.test("Hoàn tiền", () => pm.expect(has("Hoàn tiền")).to.be.true);',
        'pm.test("Đang giao hàng", () => pm.expect(mails.some((m) => m.subject.includes("Cập nhật đơn hàng") && m.body.includes("Đang giao hàng"))).to.be.true);',
        'pm.test("Đã giao thành công", () => pm.expect(mails.some((m) => m.subject.includes("Cập nhật đơn hàng") && m.body.includes("Đã giao thành công"))).to.be.true);',
        'pm.test("Đặt lại mật khẩu có link chứa token", () => pm.expect(mails.some((m) => m.subject.includes("Đặt lại mật khẩu") && /token=[A-Za-z0-9_-]{20,}/.test(m.body))).to.be.true);',
        'const dupOf = (part) => { const s = mails.filter((m) => m.subject.includes(part)).map((m) => m.subject); return s.length - new Set(s).size; };',
        'pm.test("Không gửi trùng: mỗi đơn chỉ 1 email \\"Đã nhận\\" và 1 email \\"Đã xác nhận\\"", () => { pm.expect(dupOf("Đã nhận đơn hàng")).to.eql(0); pm.expect(dupOf("đã được xác nhận")).to.eql(0); });',
      ],
    }),
    tc('Hộp thư khách B: chỉ có email của B', 'GET', '{{mailhogUrl}}/api/v2/search?kind=to&query={{otherEmail}}&limit=100', {
      auth: 'none',
      tests: [...MAIL_PARSE,
        'pm.test("Có email chào mừng", () => pm.expect(has("Chào mừng")).to.be.true);',
        'pm.test("Không nhận email đơn hàng của khách A", () => pm.expect(has("ORD-")).to.be.false);',
      ],
    }),
    tc('Email chưa đăng ký không nhận thư đặt lại mật khẩu', 'GET', '{{mailhogUrl}}/api/v2/search?kind=to&query=khong-ton-tai@test.vn&limit=10', {
      auth: 'none',
      tests: ['pm.test("0 email (API vẫn trả 202 để không lộ email nào đã đăng ký)", () => pm.expect(pm.response.json().total).to.eql(0));'],
    }),
  ]),
];

/** Webhook có ký HMAC (pre-request tự tạo body + chữ ký). */
function webhookCase(name, { status, ageSeconds = 0, amountExpr = 'Number(pm.environment.get("whAmount"))', code, result, saveForReplay }) {
  const tests = [];
  if (code) tests.push(...expectCode(code));
  if (result) tests.push(...expectField(result, 'pm.response.json().result', result));
  return tc(name, 'POST', '/webhooks/mock', {
    auth: 'none', status, rawBody: '{{whBody}}', headers: { 'X-Mock-Signature': '{{whSig}}' },
    pre: [
      'const secret = pm.environment.get("mockWebhookSecret");',
      'if (!secret || secret.startsWith("<")) throw new Error("Chưa điền mockWebhookSecret trong environment");',
      'const body = JSON.stringify({',
      '  eventId: "pm-" + pm.variables.replaceIn("{{$guid}}"),',
      '  paymentId: pm.environment.get("whPaymentId"),',
      '  status: "SUCCEEDED",',
      `  amount: ${amountExpr},`,
      `  timestamp: Math.floor(Date.now() / 1000) - ${ageSeconds}`,
      '});',
      'pm.environment.set("whBody", body);',
      'pm.environment.set("whSig", CryptoJS.HmacSHA256(body, secret).toString(CryptoJS.enc.Hex));',
      ...(saveForReplay ? ['// whBody/whSig giữ nguyên cho request "Gửi lại y hệt" ngay sau'] : []),
    ],
    tests,
  });
}

// ---------------------------------------------------------------- xuất file
const collection = {
  info: {
    name: 'Omni E-commerce — Test chức năng',
    description: [
      'Bộ test chức năng qua API Gateway (SRS-OMNI-ECOM-001).',
      '1. Import kèm environment "Omni Local", chọn environment đó ở góc phải.',
      '2. Chạy theo thứ tự thư mục 00 → 10 (folder sau dùng biến do folder trước lưu).',
      '3. Bấm từng request, hoặc chuột phải vào collection → Run để chạy cả bộ.',
      'Request tên "[Lỗi] ..." là test case mong đợi lỗi — PASS khi hệ thống trả đúng mã lỗi.',
    ].join('\n'),
    schema: 'https://schema.getpostman.com/json/collection/v2.1.0/collection.json',
  },
  auth: { type: 'bearer', bearer: [{ key: 'token', value: '{{token}}', type: 'string' }] },
  item: items,
};
const environment = {
  name: 'Omni Local',
  values: [
    { key: 'baseUrl', value: 'http://localhost:8080/api/v1', type: 'default', enabled: true },
    { key: 'mailhogUrl', value: 'http://localhost:8025', type: 'default', enabled: true },
    { key: 'password', value: 'Matkhau123', type: 'default', enabled: true },
    { key: 'mockWebhookSecret', value: '<dán MOCK_WEBHOOK_SECRET trong .env>', type: 'secret', enabled: true },
    ...['customerEmail', 'otherEmail', 'token', 'refreshToken', 'oldRefreshToken', 'otherToken', 'adminToken', 'addressId',
      'productId', 'productSlug', 'newSkuCode', 'newSkuId', 'idemKey', 'tmpKey', 'orderId', 'paymentId', 'b2Before',
      'failOrderId', 'failPaymentId', 'shipOrderId', 'shipPaymentId', 'whOrderId', 'whAmount', 'whPaymentId', 'whBody', 'whSig',
      'adminUserId', 'refundKey']
      .map((key) => ({ key, value: '', type: 'default', enabled: true })),
  ],
};
writeFileSync(join(OUT, 'Omni.postman_collection.json'), JSON.stringify(collection, null, 2));
writeFileSync(join(OUT, 'Omni-local.postman_environment.json'), JSON.stringify(environment, null, 2));
const count = items.reduce((n, f) => n + f.item.length, 0);
console.log(`Đã tạo collection: ${items.length} thư mục, ${count} test case`);
