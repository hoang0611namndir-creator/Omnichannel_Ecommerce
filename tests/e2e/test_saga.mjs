// Saga đầu-cuối Order ↔ Payment qua Gateway. Chạy: MOCK_WEBHOOK_SECRET=... node test_saga.mjs
import { randomUUID, createHmac } from 'node:crypto';

const G = 'http://localhost:8080/api/v1';
const SECRET = process.env.MOCK_WEBHOOK_SECRET;
const B2 = 'd0000000-0000-0000-0000-000000000041';
const ADDRESS = { recipientName: 'Khach Saga', phone: '0912345678', addressLine: '1 Le Loi',
  ward: 'Ben Nghe', district: 'Quan 1', province: 'TP HCM' };

async function api(method, path, { token, body, headers = {}, raw } = {}) {
  const res = await fetch(G + path, {
    method,
    headers: { 'content-type': 'application/json', ...(token ? { authorization: 'Bearer ' + token } : {}), ...headers },
    body: raw ?? (body === undefined ? undefined : JSON.stringify(body)),
  });
  const text = await res.text();
  let json; try { json = text ? JSON.parse(text) : null; } catch { json = text; }
  return { status: res.status, body: json };
}
let step = 0;
function check(name, cond, info) {
  step++;
  console.log(`${cond ? 'OK  ' : 'FAIL'} ${String(step).padStart(2)}. ${name}${info ? '  | ' + info : ''}`);
  if (!cond) process.exitCode = 1;
}
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
async function until(fn, pred, ms = 10000) {
  let last;
  for (let t = 0; t < ms; t += 300) { last = await fn(); if (pred(last)) return last; await sleep(300); }
  return last;
}
async function customer(tag) {
  const email = `${tag}${Date.now()}${Math.floor(Math.random() * 1e6)}@test.vn`;
  await api('POST', '/auth/register', { body: { email, password: 'Matkhau123', fullName: 'Saga ' + tag } });
  return (await api('POST', '/auth/login', { body: { email, password: 'Matkhau123' } })).body.accessToken;
}
const avail = async () => (await api('GET', `/inventory/availability?skuIds=${B2}`)).body[0].available;
async function placeOrder(token, qty = 1) {
  const r = await api('POST', '/orders', { token, body: { items: [{ skuId: B2, quantity: qty }], shippingAddress: ADDRESS },
    headers: { 'Idempotency-Key': randomUUID() } });
  return r.body;
}
const payment = (token, orderId) => until(() => api('GET', `/payments/orders/${orderId}`, { token }), (r) => r.status === 200);
const order = (token, id, status) => until(() => api('GET', `/orders/${id}`, { token }), (r) => r.body.status === status);
function signedWebhook(fields, { secret = SECRET, timestamp = Math.floor(Date.now() / 1000) } = {}) {
  const raw = JSON.stringify({ eventId: 'test-' + randomUUID(), timestamp, ...fields });
  return { raw, sig: createHmac('sha256', secret).update(raw).digest('hex') };
}
const sendWebhook = ({ raw, sig }) => api('POST', '/webhooks/mock', { raw, headers: { 'X-Mock-Signature': sig } });

const A = await customer('a');
const B = await customer('b');

console.log('== Luồng thành công: đặt hàng → order.created → Payment → khách trả tiền → webhook → CONFIRMED');
let before = await avail();
const o1 = await placeOrder(A, 2);
let p = await payment(A, o1.id);
check('Payment tạo giao dịch PENDING từ order.created', p.status === 200 && p.body.status === 'PENDING'
  && p.body.amount === o1.grandTotal, `amount=${p.body.amount} url=${p.body.checkoutUrl}`);
let r = await api('POST', `/payments/${p.body.id}/mock/success`, { token: A });
check('Bấm "Thành công" trên cổng giả → 202', r.status === 202);
let o = await order(A, o1.id, 'CONFIRMED');
check('Webhook → payment.succeeded → đơn CONFIRMED', o.body.status === 'CONFIRMED' && o.body.paymentStatus === 'SUCCEEDED');
p = await api('GET', `/payments/${p.body.id}`, { token: A });
check('Giao dịch SUCCEEDED, lịch sử có bước WEBHOOK', p.body.status === 'SUCCEEDED'
  && p.body.history.some((h) => h.source === 'WEBHOOK'), p.body.history.map((h) => `${h.fromStatus}->${h.toStatus}(${h.source})`).join(' '));
check('Kho đã trừ thật 2 cái', (await avail()) === before - 2);

console.log('== Luồng thất bại → bù trừ');
before = await avail();
const o2 = await placeOrder(A);
p = await payment(A, o2.id);
await api('POST', `/payments/${p.body.id}/mock/fail`, { token: A });
o = await order(A, o2.id, 'CANCELLED');
check('payment.failed → đơn CANCELLED (bù)', o.body.status === 'CANCELLED' && o.body.paymentStatus === 'FAILED', o.body.cancelReason);
check('… kho được nhả lại', (await avail()) === before);
r = await api('POST', `/payments/${p.body.id}/mock/success`, { token: A });
check('Bấm thanh toán lại giao dịch đã FAILED → 409', r.status === 409, r.body.code);

console.log('== Bảo mật webhook (gọi thẳng qua Gateway)');
const o3 = await placeOrder(A);
p = await payment(A, o3.id);
const pid = p.body.id;
r = await sendWebhook(signedWebhook({ paymentId: pid, status: 'SUCCEEDED', amount: o3.grandTotal }, { secret: 'sai-secret-1234567890' }));
check('Sai chữ ký → 401', r.status === 401, r.body.code);
r = await sendWebhook(signedWebhook({ paymentId: pid, status: 'SUCCEEDED', amount: o3.grandTotal }, { timestamp: Math.floor(Date.now() / 1000) - 3600 }));
check('Timestamp cũ 1 giờ (replay) → 400', r.status === 400, r.body.code);
r = await sendWebhook(signedWebhook({ paymentId: pid, status: 'SUCCEEDED', amount: 1000 }));
check('Sai số tiền → 400, không xác nhận đơn', r.status === 400 && (await api('GET', `/orders/${o3.id}`, { token: A })).body.status === 'PENDING', r.body.code);
const good = signedWebhook({ paymentId: pid, status: 'SUCCEEDED', amount: o3.grandTotal });
r = await sendWebhook(good);
check('Webhook hợp lệ → PROCESSED', r.status === 200 && r.body.result === 'PROCESSED');
r = await sendWebhook(good);
check('Gửi lại y hệt (cùng eventId) → DUPLICATE', r.status === 200 && r.body.result === 'DUPLICATE');
r = await sendWebhook(signedWebhook({ paymentId: pid, status: 'FAILED', amount: o3.grandTotal }));
check('Webhook FAILED đến sau SUCCEEDED → IGNORED', r.status === 200 && r.body.result === 'IGNORED');
o = await order(A, o3.id, 'CONFIRMED');
check('Đơn CONFIRMED đúng 1 lần', o.body.status === 'CONFIRMED' && o.body.history.filter((h) => h.toStatus === 'CONFIRMED').length === 1);

console.log('== Hủy đơn đã thanh toán → hoàn tiền (hành động bù)');
r = await api('POST', `/orders/${o3.id}/cancel`, { token: A, body: { reason: 'Đổi ý sau khi trả tiền' } });
check('Hủy CONFIRMED → REFUND_PENDING', r.body.status === 'CANCELLED' && r.body.paymentStatus === 'REFUND_PENDING');
o = await until(() => api('GET', `/orders/${o3.id}`, { token: A }), (x) => x.body.paymentStatus === 'REFUNDED');
check('Payment hoàn tiền → refund.completed → đơn REFUNDED', o.body.paymentStatus === 'REFUNDED');
p = await api('GET', `/payments/${pid}`, { token: A });
check('Giao dịch REFUNDED, refundedAmount = amount', p.body.status === 'REFUNDED' && p.body.refundedAmount === p.body.amount);

console.log('== Tiền về SAU khi đơn đã hủy → tự hoàn tiền');
const o4 = await placeOrder(A);
p = await payment(A, o4.id);
await api('POST', `/orders/${o4.id}/cancel`, { token: A, body: { reason: 'Hủy trước khi trả' } });
p = await until(() => api('GET', `/payments/${p.body.id}`, { token: A }), (x) => x.body.status === 'EXPIRED');
check('order.cancelled → giao dịch PENDING thành EXPIRED', p.body.status === 'EXPIRED');
r = await sendWebhook(signedWebhook({ paymentId: p.body.id, status: 'SUCCEEDED', amount: o4.grandTotal }));
check('Cổng vẫn báo đã thu tiền → ghi nhận (webhook là nguồn sự thật)', r.body.result === 'PROCESSED');
p = await until(() => api('GET', `/payments/${p.body.id}`, { token: A }), (x) => x.body.status === 'REFUNDED');
o = await until(() => api('GET', `/orders/${o4.id}`, { token: A }), (x) => x.body.paymentStatus === 'REFUNDED');
check('Order yêu cầu hoàn → Payment hoàn tiền tự động', p.body.status === 'REFUNDED' && o.body.status === 'CANCELLED'
  && o.body.paymentStatus === 'REFUNDED', p.body.history.map((h) => h.toStatus).join('→'));

console.log('== Phân quyền');
r = await api('GET', `/payments/orders/${o1.id}`, { token: B });
check('Khách B xem thanh toán của A → 404', r.status === 404);
const o5 = await placeOrder(A);
const p5 = await payment(A, o5.id);
r = await api('POST', `/payments/${p5.body.id}/mock/success`, { token: B });
check('Khách B bấm thanh toán hộ đơn của A → 404', r.status === 404);
r = await api('GET', '/payments', { token: A });
check('Khách xem danh sách mọi giao dịch → 403', r.status === 403);
const ADM = (await api('POST', '/auth/login', { body: { email: 'admin@omni.local', password: 'Admin@123' } })).body.accessToken;
r = await api('GET', '/payments?status=REFUNDED', { token: ADM });
check('Admin xem danh sách giao dịch', r.status === 200 && r.body.totalItems >= 2, `REFUNDED=${r.body.totalItems}`);
