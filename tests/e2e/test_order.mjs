// Kiểm thử Order & Inventory qua Gateway (8080). Chạy: node test_order.mjs
import { randomUUID } from 'node:crypto';

const G = 'http://localhost:8080/api/v1';
const RMQ = 'http://localhost:15672/api';
const RMQ_AUTH = 'Basic ' + Buffer.from('omni:omni_pw').toString('base64');
const SKU = {
  AO_M: 'd0000000-0000-0000-0000-000000000011',
  B2: 'd0000000-0000-0000-0000-000000000041',
  X1: 'd0000000-0000-0000-0000-000000000031',
  FLASH: 'd0000000-0000-0000-0000-000000000101',
};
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
const short = (o) => JSON.stringify(o).slice(0, 170);
let step = 0;
function check(name, cond, info) {
  step++;
  console.log(`${cond ? 'OK  ' : 'FAIL'} ${String(step).padStart(2)}. ${name}${info ? '  | ' + info : ''}`);
  if (!cond) process.exitCode = 1;
}
async function newCustomer(tag) {
  const email = `${tag}${Date.now()}${Math.floor(Math.random() * 1e6)}@test.vn`;
  await api('POST', '/auth/register', { body: { email, password: 'Matkhau123', fullName: 'Khach ' + tag } });
  const r = await api('POST', '/auth/login', { body: { email, password: 'Matkhau123' } });
  return r.body.accessToken;
}
async function avail(skuId) {
  const r = await api('GET', `/inventory/availability?skuIds=${skuId}`);
  return r.body[0]?.available;
}
async function publishPaymentEvent(eventType, payload, eventId = randomUUID()) {
  const envelope = { eventId, eventType, eventVersion: 1, occurredAt: new Date().toISOString(),
    correlationId: 'test-' + eventId.slice(0, 8), producer: 'payment-service(test)', payload };
  const res = await fetch(`${RMQ}/exchanges/%2F/ecommerce.events/publish`, {
    method: 'POST', headers: { authorization: RMQ_AUTH, 'content-type': 'application/json' },
    body: JSON.stringify({ properties: { content_type: 'application/json', message_id: eventId },
      routing_key: eventType, payload: JSON.stringify(envelope), payload_encoding: 'string' }),
  });
  return (await res.json()).routed;
}
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
async function waitStatus(token, orderId, status, ms = 8000) {
  for (let t = 0; t < ms; t += 300) {
    const r = await api('GET', `/orders/${orderId}`, { token });
    if (r.body.status === status) return r.body;
    await sleep(300);
  }
  return (await api('GET', `/orders/${orderId}`, { token })).body;
}

const A = await newCustomer('a');
const B = await newCustomer('b');

console.log('== Tồn kho & giỏ hàng');
let r = await api('GET', `/inventory/availability?skuIds=${SKU.AO_M},${SKU.FLASH}`);
check('Khách vãng lai xem còn hàng', r.status === 200, short(r.body));
const aoBefore = await avail(SKU.AO_M);
r = await api('PUT', '/cart/items', { token: A, body: { skuId: SKU.AO_M, quantity: 2 } });
check('Thêm áo x2 vào giỏ', r.status === 200 && r.body.items.length === 1, `subtotal=${r.body.subtotal}`);
r = await api('PUT', '/cart/items', { token: A, body: { skuId: SKU.B2, quantity: 1 } });
check('Thêm tai nghe x1, giỏ có giá live từ Catalog', r.status === 200 && r.body.subtotal === 2 * 199000 + 890000,
  `subtotal=${r.body.subtotal}, checkoutReady=${r.body.checkoutReady}`);
r = await api('PUT', '/cart/items', { token: A, body: { skuId: SKU.B2, quantity: 6 } });
check('Vượt giới hạn mỗi đơn (B2 tối đa 5) → 422 QUANTITY_EXCEEDS_LIMIT', r.status === 422 && r.body.code === 'QUANTITY_EXCEEDS_LIMIT', r.body.code);
r = await api('GET', '/cart');
check('Xem giỏ không đăng nhập → 401', r.status === 401);

console.log('== Đặt hàng + Idempotency-Key');
r = await api('POST', '/orders', { token: A, body: { shippingAddress: ADDRESS } });
check('Thiếu Idempotency-Key → 400', r.status === 400, r.body.code);
const K1 = randomUUID();
r = await api('POST', '/orders', { token: A, body: { shippingAddress: ADDRESS, note: 'Giao giờ hành chính' }, headers: { 'Idempotency-Key': K1 } });
const o1 = r.body;
check('Đặt hàng từ giỏ → 201 PENDING', r.status === 201 && o1.status === 'PENDING',
  `${o1.orderCode} total=${o1.grandTotal} items=${o1.items?.length}`);
check('Tổng tiền tính ở server đúng', o1.grandTotal === 2 * 199000 + 890000);
check('Đã giữ kho: áo khả dụng giảm 2', (await avail(SKU.AO_M)) === aoBefore - 2);
r = await api('GET', '/cart', { token: A });
check('Đặt từ giỏ xong → giỏ trống', r.body.items.length === 0);
r = await api('POST', '/orders', { token: A, body: { shippingAddress: ADDRESS, note: 'Giao giờ hành chính' }, headers: { 'Idempotency-Key': K1 } });
check('Gửi lại cùng key, cùng nội dung → 200, trả đơn cũ', r.status === 200 && r.body.id === o1.id
  && r.headers.get('idempotent-replayed') === 'true');
check('… và KHÔNG giữ kho lần 2', (await avail(SKU.AO_M)) === aoBefore - 2);
r = await api('POST', '/orders', { token: A, body: { shippingAddress: ADDRESS, note: 'Ghi chú khác' }, headers: { 'Idempotency-Key': K1 } });
check('Cùng key, khác nội dung → 409', r.status === 409, r.body.code);
const K2 = randomUUID();
const dup = await Promise.all([1, 2, 3, 4, 5].map(() => api('POST', '/orders',
  { token: A, body: { items: [{ skuId: SKU.AO_M, quantity: 1 }], shippingAddress: ADDRESS }, headers: { 'Idempotency-Key': K2 } })));
const ids = new Set(dup.map((x) => x.body.id));
check('5 request song song cùng key → chỉ 1 đơn', ids.size === 1 && dup.every((x) => [200, 201].includes(x.status)),
  dup.map((x) => x.status).join(','));
check('… giữ kho đúng 1 lần (áo giảm thêm 1)', (await avail(SKU.AO_M)) === aoBefore - 3);

console.log('== Xem & hủy đơn');
r = await api('GET', '/orders', { token: A });
check('Danh sách đơn của tôi', r.status === 200 && r.body.totalItems === 2, `total=${r.body.totalItems}`);
r = await api('GET', `/orders/${o1.id}`, { token: B });
check('Khách khác xem đơn của A → 404', r.status === 404);
r = await api('POST', `/orders/${o1.id}/cancel`, { token: A, body: { reason: 'Đổi ý' } });
check('Khách hủy đơn PENDING → CANCELLED', r.status === 200 && r.body.status === 'CANCELLED',
  r.body.history?.map((h) => `${h.fromStatus}->${h.toStatus}`).join(' '));
check('… nhả kho: áo khả dụng tăng lại 2', (await avail(SKU.AO_M)) === aoBefore - 1);
r = await api('POST', `/orders/${o1.id}/cancel`, { token: A, body: {} });
check('Hủy lần 2 → 200, idempotent (FR-ORD-020)', r.status === 200 && r.body.status === 'CANCELLED', r.body.code);
check('… không nhả kho lần 2', (await avail(SKU.AO_M)) === aoBefore - 1);
r = await api('POST', '/orders', { token: A, body: { items: [{ skuId: SKU.X1, quantity: 3 }], shippingAddress: ADDRESS }, headers: { 'Idempotency-Key': randomUUID() } });
check('Mua quá giới hạn mỗi đơn (X1 tối đa 2) → 422', r.status === 422, r.body.code);

console.log('== Saga: kết quả thanh toán qua RabbitMQ');
const b2Before = await avail(SKU.B2);
r = await api('POST', '/orders', { token: A, body: { items: [{ skuId: SKU.B2, quantity: 2 }], shippingAddress: ADDRESS }, headers: { 'Idempotency-Key': randomUUID() } });
const o2 = r.body;
const payEventId = randomUUID();
const routed = await publishPaymentEvent('payment.succeeded', { orderId: o2.id, paymentId: randomUUID(), amount: o2.grandTotal }, payEventId);
let d = await waitStatus(A, o2.id, 'CONFIRMED');
check('payment.succeeded → CONFIRMED', routed && d.status === 'CONFIRMED' && d.paymentStatus === 'SUCCEEDED', `${d.status}/${d.paymentStatus}`);
await publishPaymentEvent('payment.succeeded', { orderId: o2.id, paymentId: randomUUID(), amount: o2.grandTotal }, payEventId);
await sleep(1500);
check('Gửi lại event trùng eventId → kho chỉ trừ 1 lần', (await avail(SKU.B2)) === b2Before - 2, `available=${await avail(SKU.B2)}`);

r = await api('POST', '/orders', { token: A, body: { items: [{ skuId: SKU.B2, quantity: 1 }], shippingAddress: ADDRESS }, headers: { 'Idempotency-Key': randomUUID() } });
const o3 = r.body;
await publishPaymentEvent('payment.failed', { orderId: o3.id, paymentId: randomUUID(), reason: 'Thẻ bị từ chối' });
d = await waitStatus(A, o3.id, 'CANCELLED');
check('payment.failed → CANCELLED + nhả kho (bù)', d.status === 'CANCELLED' && d.paymentStatus === 'FAILED'
  && (await avail(SKU.B2)) === b2Before - 2, d.cancelReason);

const ADM = (await api('POST', '/auth/login', { body: { email: 'admin@omni.local', password: 'Admin@123' } })).body.accessToken;
r = await api('POST', `/orders/${o2.id}/ship`, { token: A });
check('Khách gọi API giao hàng → 403', r.status === 403);
r = await api('POST', `/orders/${o2.id}/ship`, { token: ADM });
check('Nhân viên chuyển CONFIRMED → SHIPPING', r.status === 200 && r.body.status === 'SHIPPING');
r = await api('POST', `/orders/${o2.id}/cancel`, { token: A, body: {} });
check('Hủy đơn đang giao → 409', r.status === 409, r.body.code);

console.log('== Hủy đơn đã thanh toán → trả kho + yêu cầu hoàn tiền');
r = await api('POST', '/orders', { token: A, body: { items: [{ skuId: SKU.B2, quantity: 1 }], shippingAddress: ADDRESS }, headers: { 'Idempotency-Key': randomUUID() } });
const o4 = r.body;
await publishPaymentEvent('payment.succeeded', { orderId: o4.id, paymentId: randomUUID(), amount: o4.grandTotal });
await waitStatus(A, o4.id, 'CONFIRMED');
r = await api('POST', `/orders/${o4.id}/cancel`, { token: A, body: { reason: 'Không cần nữa' } });
check('Hủy CONFIRMED → CANCELLED, paymentStatus REFUND_PENDING', r.body.status === 'CANCELLED' && r.body.paymentStatus === 'REFUND_PENDING');
check('… hàng trả về kho', (await avail(SKU.B2)) === b2Before - 2);
await publishPaymentEvent('refund.completed', { orderId: o4.id, refundId: randomUUID(), amount: o4.grandTotal });
await sleep(1500);
r = await api('GET', `/orders/${o4.id}`, { token: A });
check('refund.completed → REFUNDED', r.body.paymentStatus === 'REFUNDED');

console.log('== Đơn để test job hết hạn (giữ kho 2 phút)');
r = await api('POST', '/orders', { token: B, body: { items: [{ skuId: SKU.AO_M, quantity: 1 }], shippingAddress: ADDRESS }, headers: { 'Idempotency-Key': randomUUID() } });
console.log(`EXPIRY_ORDER=${r.body.id} expiresAt=${r.body.reservationExpiresAt}`);
console.log(`EXPIRY_TOKEN=${B}`);
