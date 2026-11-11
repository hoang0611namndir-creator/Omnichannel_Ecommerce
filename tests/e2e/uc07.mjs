// UC-07: Notification chết KHÔNG làm hỏng đặt hàng; bật lại thì gửi đủ, mỗi event đúng 1 email.
// Chạy theo 3 pha, giữa các pha tự tắt / bật notification-service:
//   node uc07.mjs phase1   (Notification đang chạy)
//   ...tắt notification-service...
//   node uc07.mjs phase2   (Notification đang tắt)
//   ...bật lại notification-service...
//   node uc07.mjs phase3
import { randomUUID } from 'node:crypto';
import { readFileSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';

const G = 'http://localhost:8080/api/v1';
const MAILHOG = 'http://localhost:8025/api/v2/messages?limit=500';
const RMQ = 'http://localhost:15672/api';
const RMQ_AUTH = 'Basic ' + Buffer.from('omni:omni_pw').toString('base64');
const STATE = join(tmpdir(), 'omni-uc07.json');
const B2 = 'd0000000-0000-0000-0000-000000000041';
const ADDRESS = { recipientName: 'Khach UC07', phone: '0912345678', addressLine: '1 Le Loi',
  ward: 'Ben Nghe', district: 'Quan 1', province: 'TP HCM' };

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
async function api(method, path, { token, body, headers = {} } = {}) {
  const res = await fetch(G + path, { method,
    headers: { 'content-type': 'application/json', ...(token ? { authorization: 'Bearer ' + token } : {}), ...headers },
    body: body === undefined ? undefined : JSON.stringify(body) });
  const text = await res.text();
  let json; try { json = text ? JSON.parse(text) : null; } catch { json = text; }
  return { status: res.status, body: json };
}
async function until(fn, pred, ms = 15000) {
  let last;
  for (let t = 0; t < ms; t += 400) { last = await fn(); if (pred(last)) return last; await sleep(400); }
  return last;
}
let failed = false;
function check(name, cond, info) {
  console.log(`${cond ? 'OK  ' : 'FAIL'} ${name}${info ? '  | ' + info : ''}`);
  if (!cond) { failed = true; process.exitCode = 1; }
}
async function mailsTo(email) {
  const data = await (await fetch(MAILHOG)).json();
  return data.items.filter((m) => (m.Raw?.To ?? []).some((t) => t.toLowerCase() === email));
}
async function queueDepth(name) {
  const q = await (await fetch(`${RMQ}/queues/%2F/${name}`, { headers: { authorization: RMQ_AUTH } })).json();
  return q.messages ?? 0;
}
/** Đặt hàng + thanh toán qua cổng giả → chờ CONFIRMED. */
async function orderAndPay(token) {
  const o = (await api('POST', '/orders', { token, body: { items: [{ skuId: B2, quantity: 1 }], shippingAddress: ADDRESS },
    headers: { 'Idempotency-Key': randomUUID() } })).body;
  const p = await until(() => api('GET', `/payments/orders/${o.id}`, { token }), (r) => r.status === 200);
  await api('POST', `/payments/${p.body.id}/mock/success`, { token });
  return (await until(() => api('GET', `/orders/${o.id}`, { token }), (r) => r.body.status === 'CONFIRMED')).body;
}

const phase = process.argv[2];
if (phase === 'phase1') {
  const email = `uc07-${Date.now()}@test.vn`;
  await api('POST', '/auth/register', { body: { email, password: 'Matkhau123', fullName: 'Nguyễn Văn UC07' } });
  const token = (await api('POST', '/auth/login', { body: { email, password: 'Matkhau123' } })).body.accessToken;
  const o = await orderAndPay(token);
  check('Notification đang chạy: đặt hàng + thanh toán → CONFIRMED', o.status === 'CONFIRMED', o.orderCode);
  const mails = await until(() => mailsTo(email), (m) => m.length >= 3);
  check('Nhận 3 email: chào mừng, đã nhận đơn, đã xác nhận', mails.length === 3, `${mails.length} email`);
  writeFileSync(STATE, JSON.stringify({ email, token }));
} else if (phase === 'phase2') {
  const { email, token } = JSON.parse(readFileSync(STATE, 'utf8'));
  const o = await orderAndPay(token);
  check('Notification TẮT: đặt hàng + thanh toán vẫn CONFIRMED', o.status === 'CONFIRMED', o.orderCode);
  // Số liệu Management API cập nhật ~5 s/lần → chờ thay vì đọc 1 lần
  const depth = await until(() => queueDepth('notification.all-events'), (d) => d >= 2, 15000);
  check('Event nằm chờ trong queue notification.all-events', depth >= 2, `${depth} message`);
  check('Chưa có email mới', (await mailsTo(email)).length === 3);
} else if (phase === 'phase3') {
  const { email } = JSON.parse(readFileSync(STATE, 'utf8'));
  const mails = await until(() => mailsTo(email), (m) => m.length >= 5, 30000);
  check('Bật lại: nhận bù 2 email của đơn thứ 2', mails.length === 5, `${mails.length} email`);
  await sleep(3000);
  check('Không gửi thừa (vẫn 5 email)', (await mailsTo(email)).length === 5);
  check('Queue đã xử lý hết', (await until(() => queueDepth('notification.all-events'), (d) => d === 0, 15000)) === 0);
} else {
  console.log('Dùng: node uc07.mjs phase1|phase2|phase3');
}
if (failed) console.log('=> CÓ BƯỚC THẤT BẠI');
