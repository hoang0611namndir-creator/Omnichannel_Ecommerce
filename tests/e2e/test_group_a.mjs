// Kiểm thử các nghiệp vụ SRS bổ sung (nhóm A) qua Gateway 8080. Chạy: node tests/e2e/test_group_a.mjs
// Cần: 6 service + hạ tầng đang chạy (MailHog 8025, RabbitMQ management 15672).
import { randomUUID } from 'node:crypto';

const G = 'http://localhost:8080/api/v1';
const MAILHOG = 'http://localhost:8025/api/v2';
const RMQ = 'http://localhost:15672/api';
const RMQ_AUTH = 'Basic ' + Buffer.from('omni:omni_pw').toString('base64');
const SKU = {
  AO_DEN_M: 'd0000000-0000-0000-0000-000000000013',
  JEAN_30: 'd0000000-0000-0000-0000-000000000021',
  X1: 'd0000000-0000-0000-0000-000000000031',
  B2: 'd0000000-0000-0000-0000-000000000041',
  FLASH: 'd0000000-0000-0000-0000-000000000101',
};
const PRODUCT = { AO: 'c0000000-0000-0000-0000-000000000001', JEAN: 'c0000000-0000-0000-0000-000000000002',
  X1: 'c0000000-0000-0000-0000-000000000003', B2: 'c0000000-0000-0000-0000-000000000004',
  WATCH: 'c0000000-0000-0000-0000-000000000005' };
const ADDRESS = { recipientName: 'Nguyễn Văn Test', phone: '0912345678', addressLine: '1 Lê Lợi',
  ward: 'Bến Nghé', district: 'Quận 1', province: 'TP HCM' };

async function api(method, path, { token, body, headers = {} } = {}) {
  const res = await fetch(G + path, {
    method,
    headers: { 'content-type': 'application/json', ...(token ? { authorization: 'Bearer ' + token } : {}), ...headers },
    body: body === undefined ? undefined : JSON.stringify(body),
  });
  const text = await res.text();
  let json; try { json = text ? JSON.parse(text) : null; } catch { json = text; }
  return { status: res.status, body: json, headers: res.headers };
}
let step = 0;
function check(name, cond, info) {
  step++;
  console.log(`${cond ? 'OK  ' : 'FAIL'} ${String(step).padStart(2)}. ${name}${info !== undefined ? '  | ' + info : ''}`);
  if (!cond) process.exitCode = 1;
}
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
async function until(fn, pred, ms = 10000) {
  let last;
  for (let t = 0; t < ms; t += 400) { last = await fn(); if (pred(last)) return last; await sleep(400); }
  return last;
}
async function register(tag) {
  const email = `${tag}${Date.now()}${Math.floor(Math.random() * 1e6)}@test.vn`;
  await api('POST', '/auth/register', { body: { email, password: 'Matkhau123', fullName: 'Khach ' + tag } });
  return email;
}
/** Đăng nhập; gặp 429 (Gateway giới hạn 10 lần/phút) thì chờ Retry-After rồi thử lại. */
async function login(email, password = 'Matkhau123') {
  for (;;) {
    const r = await api('POST', '/auth/login', { body: { email, password } });
    if (r.status !== 429) return r;
    const wait = Number(r.headers.get('retry-after') ?? 60);
    console.log(`   (bị giới hạn đăng nhập, chờ ${wait}s)`);
    await sleep(wait * 1000 + 500);
  }
}

/** Lấy thư mới nhất gửi tới email từ MailHog, giải mã base64 / quoted-printable. */
async function mailTo(email, subjectPart) {
  const r = await fetch(`${MAILHOG}/search?kind=to&query=${encodeURIComponent(email)}`).then((x) => x.json());
  const decodeWord = (s) => s.replace(/=\?UTF-8\?([BQ])\?([^?]*)\?=/gi, (_, enc, txt) => enc.toUpperCase() === 'B'
    ? Buffer.from(txt, 'base64').toString('utf8')
    : Buffer.from(txt.replace(/_/g, ' ').replace(/=([0-9A-F]{2})/gi, (m, h) => String.fromCharCode(parseInt(h, 16))), 'latin1').toString('utf8'));
  for (const m of r.items ?? []) {
    const subject = decodeWord((m.Content.Headers.Subject ?? [''])[0]).replace(/\s+/g, ' ');
    if (subjectPart && !subject.includes(subjectPart)) continue;
    const enc = ((m.Content.Headers['Content-Transfer-Encoding'] ?? [''])[0] || '').toLowerCase();
    let body = m.Content.Body;
    if (enc === 'base64') body = Buffer.from(body, 'base64').toString('utf8');
    if (enc === 'quoted-printable') {
      body = Buffer.from(body.replace(/=\r?\n/g, '').replace(/=([0-9A-F]{2})/gi, (_, h) => String.fromCharCode(parseInt(h, 16))), 'latin1').toString('utf8');
    }
    return { subject, body };
  }
  return null;
}
async function publish(eventType, payload, eventId = randomUUID()) {
  const envelope = { eventId, eventType, eventVersion: 1, occurredAt: new Date().toISOString(),
    correlationId: 'test-' + eventId.slice(0, 8), producer: 'test', payload };
  const res = await fetch(`${RMQ}/exchanges/%2F/ecommerce.events/publish`, {
    method: 'POST', headers: { authorization: RMQ_AUTH, 'content-type': 'application/json' },
    body: JSON.stringify({ properties: { content_type: 'application/json', message_id: eventId },
      routing_key: eventType, payload: JSON.stringify(envelope), payload_encoding: 'string' }),
  });
  return (await res.json()).routed;
}
const ids = (page) => (page.items ?? []).map((p) => p.id);
async function buyNow(token, skuId, qty = 1) {
  return api('POST', '/orders', { token, headers: { 'Idempotency-Key': randomUUID() },
    body: { items: [{ skuId, quantity: qty }], shippingAddress: ADDRESS } });
}
async function payMock(token, orderId) {
  const p = await until(() => api('GET', `/payments/orders/${orderId}`, { token }), (x) => x.status === 200);
  await api('POST', `/payments/${p.body.id}/mock/success`, { token });
  await until(() => api('GET', `/orders/${orderId}`, { token }), (x) => x.body.status === 'CONFIRMED');
  return p.body.id;
}

const ADMIN = (await login('admin@omni.local', 'Admin@123')).body.accessToken;
let r;

// ======================================================================= Identity
console.log('== FR-IAM-013 Quên / đặt lại mật khẩu');
const emailC = await register('reset');
const sessionOld = (await login(emailC)).body;
r = await api('POST', '/auth/forgot-password', { body: { email: 'khong-ton-tai-' + Date.now() + '@test.vn' } });
check('Email không tồn tại → vẫn 202 (không dò được email)', r.status === 202, r.body?.message);
r = await api('POST', '/auth/forgot-password', { body: { email: emailC.toUpperCase() } });
check('Email có thật (viết hoa) → 202 cùng thông báo', r.status === 202);
const mail = await until(() => mailTo(emailC, 'Đặt lại mật khẩu'), (m) => m && /token=/.test(m.body), 15000);
const token = mail?.body.match(/token=([A-Za-z0-9_-]+)/)?.[1];
check('Email chứa link đặt lại mật khẩu (qua outbox → RabbitMQ → Notification → MailHog)', !!token, mail?.subject);
r = await api('POST', '/auth/reset-password', { body: { token: 'sai' + token, newPassword: 'MatKhauMoi9' } });
check('Token sai → 400 INVALID_RESET_TOKEN', r.status === 400 && r.body.code === 'INVALID_RESET_TOKEN', r.body.code);
r = await api('POST', '/auth/reset-password', { body: { token, newPassword: '123' } });
check('Mật khẩu yếu → 400 VALIDATION_ERROR', r.status === 400 && r.body.code === 'VALIDATION_ERROR', r.body.code);
r = await api('POST', '/auth/reset-password', { body: { token, newPassword: 'MatKhauMoi9' } });
check('Token đúng → 204, đổi mật khẩu', r.status === 204, r.status);
r = await api('POST', '/auth/reset-password', { body: { token, newPassword: 'MatKhauKhac9' } });
check('Dùng lại token lần 2 → 400 (dùng một lần)', r.status === 400 && r.body.code === 'INVALID_RESET_TOKEN', r.body.code);
r = await api('POST', '/auth/refresh', { body: { refreshToken: sessionOld.refreshToken } });
check('Refresh token cũ bị thu hồi sau khi đặt lại', r.status === 401, r.body.code);
check('Access token cũ bị chặn NGAY sau khi đặt lại (danh sách chặn Redis)', (await api('GET', '/users/me', { token: sessionOld.accessToken })).status === 401);
check('Mật khẩu cũ không đăng nhập được', (await login(emailC)).status === 401);
check('Mật khẩu mới đăng nhập được', (await login(emailC, 'MatKhauMoi9')).status === 200);

console.log('== FR-IAM-012 Thu hồi toàn bộ phiên');
const emailD = await register('sess');
const s1 = (await login(emailD)).body;
const s2 = (await login(emailD)).body;
r = await api('POST', '/users/me/sessions/revoke', { token: s1.accessToken });
check('Đăng xuất mọi thiết bị → thu hồi ≥ 2 phiên', r.status === 200 && r.body.revokedSessions >= 2, JSON.stringify(r.body));
r = await api('POST', '/auth/refresh', { body: { refreshToken: s2.refreshToken } });
check('Phiên ở thiết bị khác không refresh được nữa', r.status === 401);
r = await api('GET', '/users/me', { token: s2.accessToken });
check('… access token đang dùng ở thiết bị khác bị chặn NGAY (không chờ hết hạn)', r.status === 401, r.body?.message);
const s3 = (await login(emailD)).body;
r = await api('POST', `/users/${s3.user.id}/sessions/revoke`, { token: s3.accessToken });
check('Khách gọi API thu hồi phiên người khác → 403 ACCESS_DENIED', r.status === 403 && r.body.code === 'ACCESS_DENIED', r.body.code);
r = await api('POST', `/users/${s3.user.id}/sessions/revoke`, { token: ADMIN });
check('ADMIN thu hồi phiên của user (có audit)', r.status === 200 && r.body.revokedSessions >= 1, JSON.stringify(r.body));
check('… refresh của user bị từ chối', (await api('POST', '/auth/refresh', { body: { refreshToken: s3.refreshToken } })).status === 401);
check('… access token của user bị chặn ngay', (await api('GET', '/users/me', { token: s3.accessToken })).status === 401);
const s3b = (await login(emailD)).body; // đăng nhập lại để dùng tiếp

console.log('== Mã lỗi theo Phụ lục B');
r = await api('GET', '/users/me');
check('Không token → 401 AUTHENTICATION_REQUIRED', r.status === 401 && r.body.code === 'AUTHENTICATION_REQUIRED', r.body.code);
r = await api('GET', '/khong-co-route');
check('Route không tồn tại (Gateway) → 404 RESOURCE_NOT_FOUND', r.status === 404 && r.body.code === 'RESOURCE_NOT_FOUND', r.body.code);
r = await api('GET', '/orders/manage', { token: s3b.accessToken });
check('Khách gọi API nhân viên → 403 ACCESS_DENIED', r.status === 403 && r.body.code === 'ACCESS_DENIED', r.body.code);

// ======================================================================= Catalog
console.log('== FR-CAT-014 Tìm theo mã SKU, thương hiệu, danh mục');
r = await api('GET', '/catalog/products?q=X1-128');
check('q = mã SKU "X1-128" → ra điện thoại X1', ids(r.body).includes(PRODUCT.X1), `${r.body.totalItems} kết quả`);
r = await api('GET', '/catalog/products?q=TechViet');
check('q = tên thương hiệu "TechViet" → ra X1 + B2', ids(r.body).includes(PRODUCT.X1) && ids(r.body).includes(PRODUCT.B2), `${r.body.totalItems} kết quả`);
r = await api('GET', '/catalog/products?q=' + encodeURIComponent('Thời trang'));
check('q = tên danh mục "Thời trang" → ra áo thun', ids(r.body).includes(PRODUCT.AO), `${r.body.totalItems} kết quả`);

console.log('== FR-CAT-015 Lọc thuộc tính biến thể / còn hàng');
r = await api('GET', '/catalog/products?attr.color=' + encodeURIComponent('Đen'));
check('attr.color=Đen → có áo/X1/B2, không có quần jean', [PRODUCT.AO, PRODUCT.X1, PRODUCT.B2].every((id) => ids(r.body).includes(id))
  && !ids(r.body).includes(PRODUCT.JEAN), `${r.body.totalItems} kết quả`);
r = await api('GET', '/catalog/products?attr.color=' + encodeURIComponent('Đen') + '&attr.size=L');
check('attr.color=Đen & size=L → không có áo (chỉ có Trắng-L, Đen-M)', !ids(r.body).includes(PRODUCT.AO), `${r.body.totalItems} kết quả`);
r = await api('GET', '/catalog/products?attr.mau-sac=x');
check('Tên thuộc tính sai định dạng → 400 VALIDATION_ERROR', r.status === 400 && r.body.code === 'VALIDATION_ERROR', r.body.code);

r = await api('POST', '/inventory/availability/republish', { token: ADMIN });
check('FR-CAT-018: phát lại trạng thái còn hàng mọi SKU cho Catalog', r.status === 200 && r.body.skus >= 9, JSON.stringify(r.body));
const flashAvail = async () => (await api('GET', `/inventory/availability?skuIds=${SKU.FLASH}`)).body[0].available;
if ((await flashAvail()) === 0) {
  await api('POST', `/inventory/stocks/${SKU.FLASH}/import`, { token: ADMIN, body: { quantity: 1, reason: 'Test lọc còn hàng' } });
}
const inStockList = () => api('GET', '/catalog/products?inStock=true&size=100').then((x) => ids(x.body));
check('Đồng hồ flash sale còn hàng → có trong inStock=true',
  (await until(inStockList, (l) => l.includes(PRODUCT.WATCH))).includes(PRODUCT.WATCH));
const buyerE = (await login(await register('flash'))).body.accessToken;
const left = await flashAvail();
const flashOrder = await buyNow(buyerE, SKU.FLASH, 1);
if (left > 1) await api('POST', `/inventory/stocks/${SKU.FLASH}/adjust`, { token: ADMIN, body: { quantity: -(left - 1), reason: 'Test' } });
check('Mua hết → event hết hàng → biến mất khỏi inStock=true',
  !(await until(inStockList, (l) => !l.includes(PRODUCT.WATCH))).includes(PRODUCT.WATCH), `order ${flashOrder.status}`);
r = await api('GET', `/catalog/products/${PRODUCT.WATCH}`);
check('Chi tiết sản phẩm: SKU có cờ inStock=false', r.body.skus?.[0]?.inStock === false);
await api('POST', `/orders/${flashOrder.body.id}/cancel`, { token: buyerE, body: { reason: 'Test' } });
check('Hủy đơn → nhả kho → còn hàng trở lại',
  (await until(inStockList, (l) => l.includes(PRODUCT.WATCH))).includes(PRODUCT.WATCH));

// ======================================================================= Order
console.log('== FR-ORD-013 Nhân viên tìm/lọc đơn  +  FR-ORD-015 OrderStatusChanged');
const emailF = await register('staff');
const F = (await login(emailF)).body.accessToken;
const oF = (await buyNow(F, SKU.B2, 1)).body;
r = await api('GET', `/orders/manage?email=${encodeURIComponent(emailF)}`, { token: ADMIN });
check('Lọc theo email khách → đúng 1 đơn', r.body.totalItems === 1 && r.body.items[0].id === oF.id, `total=${r.body.totalItems}`);
r = await api('GET', `/orders/manage?code=${oF.orderCode.slice(-6).toLowerCase()}`, { token: ADMIN });
check('Lọc theo mã đơn (một phần, không phân biệt hoa thường)', r.body.items.some((o) => o.id === oF.id), oF.orderCode);
const from = new Date(Date.now() - 60_000).toISOString();
r = await api('GET', `/orders/manage?status=PENDING&email=${encodeURIComponent(emailF)}&from=${from}`, { token: ADMIN });
check('Lọc trạng thái + khoảng thời gian', r.body.totalItems === 1);
r = await api('GET', `/orders/manage?email=${encodeURIComponent(emailF)}&from=2099-01-01T00:00:00Z`, { token: ADMIN });
check('Khoảng thời gian tương lai → 0 đơn', r.body.totalItems === 0);
const paymentF = await payMock(F, oF.id);
r = await api('POST', `/orders/${oF.id}/ship`, { token: ADMIN });
check('Nhân viên giao hàng → SHIPPING', r.body.status === 'SHIPPING');
const shipMail = await until(() => mailTo(emailF, 'Cập nhật đơn hàng'), (m) => !!m, 15000);
check('order.status-changed → email "Cập nhật đơn hàng … Đang giao hàng"', /Đang giao hàng/.test(shipMail?.body ?? ''), shipMail?.subject);

console.log('== Màn hình kho: reservation + ledger');
r = await api('GET', `/inventory/reservations?orderId=${oF.id}`, { token: ADMIN });
check('Reservation của đơn: 1 dòng COMMITTED', r.body.totalItems === 1 && r.body.items[0].status === 'COMMITTED', r.body.items?.[0]?.status);
r = await api('GET', `/inventory/movements?skuId=${SKU.B2}&type=COMMIT&size=5`, { token: ADMIN });
check('Ledger COMMIT của B2 (mới nhất trước)', r.status === 200 && r.body.items.length > 0 && r.body.items.every((m) => m.type === 'COMMIT'));
r = await api('GET', '/inventory/movements', { token: F });
check('Khách xem ledger → 403', r.status === 403);

// ======================================================================= Payment
console.log('== FR-PAY-014..017 Hoàn tiền thủ công (FINANCE_STAFF/ADMIN)');
const total = oF.grandTotal;
const K = randomUUID();
r = await api('POST', `/payments/${paymentF}/refunds`, { token: ADMIN, body: { amount: 100000, reason: 'Bồi thường giao chậm' } });
check('Thiếu Idempotency-Key → 400', r.status === 400 && r.body.code === 'IDEMPOTENCY_KEY_REQUIRED', r.body.code);
r = await api('POST', `/payments/${paymentF}/refunds`, { token: F, headers: { 'Idempotency-Key': K }, body: { amount: 1, reason: 'x' } });
check('Khách tự hoàn tiền → 403', r.status === 403);
r = await api('POST', `/payments/${paymentF}/refunds`, { token: ADMIN, headers: { 'Idempotency-Key': K }, body: { amount: 100000, reason: '' } });
check('Thiếu lý do → 400', r.status === 400);
r = await api('POST', `/payments/${paymentF}/refunds`, { token: ADMIN, headers: { 'Idempotency-Key': K }, body: { amount: 100000, reason: 'Bồi thường giao chậm' } });
check('Hoàn một phần 100.000 → 201 SUCCEEDED', r.status === 201 && r.body.status === 'SUCCEEDED' && r.body.requestedByType === 'STAFF', r.body.status);
const refund1 = r.body.id;
r = await api('POST', `/payments/${paymentF}/refunds`, { token: ADMIN, headers: { 'Idempotency-Key': K }, body: { amount: 100000, reason: 'Bồi thường giao chậm' } });
check('Gửi lại cùng key → 200 trả refund cũ, không hoàn lần 2', r.status === 200 && r.body.id === refund1
  && r.headers.get('idempotent-replayed') === 'true');
r = await api('POST', `/payments/${paymentF}/refunds`, { token: ADMIN, headers: { 'Idempotency-Key': K }, body: { amount: 5000, reason: 'Khác' } });
check('Cùng key, khác số tiền → 409 IDEMPOTENCY_KEY_REUSED', r.status === 409 && r.body.code === 'IDEMPOTENCY_KEY_REUSED', r.body.code);
r = await api('POST', `/payments/${paymentF}/refunds`, { token: ADMIN, headers: { 'Idempotency-Key': randomUUID() }, body: { amount: total, reason: 'Quá số' } });
check('Hoàn vượt số còn lại → 422 REFUND_EXCEEDS_PAID', r.status === 422 && r.body.code === 'REFUND_EXCEEDS_PAID', JSON.stringify(r.body.details));
r = await api('GET', `/payments/${paymentF}`, { token: ADMIN });
check('Giao dịch PARTIALLY_REFUNDED, refundedAmount = 100.000', r.body.status === 'PARTIALLY_REFUNDED' && r.body.refundedAmount === 100000,
  `${r.body.status} ${r.body.refundedAmount}`);
check('refund.completed → đơn paymentStatus PARTIALLY_REFUNDED',
  (await until(() => api('GET', `/orders/${oF.id}`, { token: F }), (x) => x.body.paymentStatus === 'PARTIALLY_REFUNDED')).body.paymentStatus === 'PARTIALLY_REFUNDED');
r = await api('POST', `/payments/${paymentF}/refunds`, { token: ADMIN, headers: { 'Idempotency-Key': randomUUID() }, body: { reason: 'Hoàn nốt' } });
check('Không ghi số tiền = hoàn hết phần còn lại', r.status === 201 && r.body.amount === total - 100000, r.body.amount);
r = await api('POST', `/payments/${paymentF}/refunds`, { token: ADMIN, headers: { 'Idempotency-Key': randomUUID() }, body: { reason: 'Lần nữa' } });
check('Đã hoàn hết → 409 PAYMENT_NOT_REFUNDABLE', r.status === 409 && r.body.code === 'PAYMENT_NOT_REFUNDABLE', r.body.code);
r = await api('GET', `/payments/${paymentF}/refunds`, { token: F });
check('Khách xem lịch sử hoàn tiền của mình: 2 lần, tổng = số đã trả',
  r.body.length === 2 && r.body.reduce((s, x) => s + x.amount, 0) === total);
check('… đơn REFUNDED', (await until(() => api('GET', `/orders/${oF.id}`, { token: F }), (x) => x.body.paymentStatus === 'REFUNDED')).body.paymentStatus === 'REFUNDED');

// ======================================================================= Saga / DLQ
console.log('== FR-SAGA-010 Quan sát saga + bù thủ công');
const G2 = (await login(await register('saga'))).body.accessToken;
const oG = (await buyNow(G2, SKU.B2, 1)).body;
const b2Before = (await api('GET', `/inventory/availability?skuIds=${SKU.B2}`)).body[0].available;
await publish('payment.succeeded', { orderId: oG.id, paymentId: randomUUID(), amount: 1000 });
r = await until(() => api('GET', `/orders/ops/sagas?orderId=${oG.id}`, { token: ADMIN }), (x) => x.body.items?.[0]?.state === 'MANUAL_INTERVENTION');
check('Thanh toán lệch số tiền → saga MANUAL_INTERVENTION, đơn vẫn PENDING',
  r.body.items?.[0]?.state === 'MANUAL_INTERVENTION' && r.body.items[0].orderStatus === 'PENDING', r.body.items?.[0]?.lastError);
r = await api('GET', '/orders/ops/sagas?state=MANUAL_INTERVENTION', { token: ADMIN });
check('Lọc saga cần xử lý tay', r.body.items.some((s) => s.orderId === oG.id), `total=${r.body.totalItems}`);
r = await api('POST', `/orders/ops/sagas/${oG.id}/compensate`, { token: G2, body: { reason: 'x' } });
check('Khách gọi API vận hành → 403', r.status === 403);
r = await api('POST', `/orders/ops/sagas/${oG.id}/compensate`, { token: ADMIN, body: { reason: 'Lệch tiền, hủy và hoàn' } });
check('Nhân viên kích hoạt bù → CANCELLED + REFUND_PENDING (tiền đã thu phải hoàn)',
  r.status === 200 && r.body.status === 'CANCELLED' && r.body.paymentStatus === 'REFUND_PENDING', `${r.body.status} ${r.body.paymentStatus}`);
check('… nhả kho', (await api('GET', `/inventory/availability?skuIds=${SKU.B2}`)).body[0].available === b2Before + 1);
r = await api('GET', `/orders/ops/sagas?orderId=${oG.id}`, { token: ADMIN });
check('… saga COMPENSATED, bước MANUAL_COMPENSATION', r.body.items[0].state === 'COMPENSATED' && r.body.items[0].currentStep === 'MANUAL_COMPENSATION');
r = await api('POST', `/orders/ops/sagas/${oG.id}/compensate`, { token: ADMIN, body: {} });
check('Bù lần 2 → 409 (đơn không còn PENDING)', r.status === 409, r.body.code);

console.log('== FR-SAGA-010 DLQ: xem + phát lại');
const poisonId = randomUUID();
await publish('payment.failed', { orderId: 'khong-phai-uuid', paymentId: randomUUID() }, poisonId);
r = await until(() => api('GET', '/orders/ops/dlq', { token: ADMIN }), (x) => x.body.messages?.some((m) => m.eventId === poisonId), 20000);
check('Message lỗi → retry 3 lần → vào order.payment-events.dlq, xem được', r.body.messages?.some((m) => m.eventId === poisonId),
  `dlq=${r.body.stats?.dlqMessages} reason=${r.body.messages?.find((m) => m.eventId === poisonId)?.reason}`);
const dlqBefore = r.body.stats.dlqMessages;
r = await api('GET', '/orders/ops/dlq', { token: ADMIN });
check('Xem DLQ không lấy mất message (peek)', r.body.stats.dlqMessages === dlqBefore);
r = await api('POST', '/orders/ops/dlq/replay', { token: ADMIN });
check('Phát lại DLQ → message về queue gốc', r.status === 200 && r.body.replayed >= 1, JSON.stringify(r.body));
r = await until(() => api('GET', '/orders/ops/dlq', { token: ADMIN }), (x) => x.body.messages?.some((m) => m.eventId === poisonId), 20000);
check('Message vẫn lỗi → quay lại DLQ (không mất, không lặp vô hạn)', r.body.messages?.some((m) => m.eventId === poisonId));
r = await api('GET', '/payments/ops/dlq', { token: ADMIN });
check('DLQ của Payment xem được', r.status === 200 && r.body.stats.queue === 'payment.order-events', JSON.stringify(r.body.stats));
// dọn message độc khỏi DLQ để lần chạy sau sạch
await fetch(`${RMQ}/queues/%2F/order.payment-events.dlq/contents`, { method: 'DELETE', headers: { authorization: RMQ_AUTH } });

console.log(process.exitCode ? '\nCÓ BƯỚC FAIL' : `\nTẤT CẢ ${step} BƯỚC OK`);
