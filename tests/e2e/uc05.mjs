// UC-05: N khách (mỗi người 1 tài khoản) bắn đồng thời lệnh mua SKU chỉ còn 1 cái.
import { randomUUID } from 'node:crypto';

const G = 'http://localhost:8080/api/v1';
const FLASH = 'd0000000-0000-0000-0000-000000000101';
const N = Number(process.argv[2] ?? 100);
const ADDRESS = { recipientName: 'Khach UC05', phone: '0912345678', addressLine: '1 Le Loi',
  ward: 'Ben Nghe', district: 'Quan 1', province: 'TP HCM' };
const post = (path, body, headers = {}) => fetch(G + path, {
  method: 'POST', headers: { 'content-type': 'application/json', ...headers }, body: JSON.stringify(body) });

console.log(`Tạo ${N} tài khoản...`);
const run = Date.now();
const tokens = await Promise.all(Array.from({ length: N }, async (_, i) => {
  const email = `uc05-${run}-${i}@test.vn`;
  await post('/auth/register', { email, password: 'Matkhau123', fullName: 'UC05 ' + i });
  const r = await post('/auth/login', { email, password: 'Matkhau123' });
  return (await r.json()).accessToken;
}));
const before = (await (await fetch(`${G}/inventory/availability?skuIds=${FLASH}`)).json())[0].available;
console.log(`Khả dụng trước: ${before}. Bắn ${N} lệnh mua cùng lúc...`);

const t0 = performance.now();
const results = await Promise.all(tokens.map(async (token) => {
  const res = await post('/orders', { items: [{ skuId: FLASH, quantity: 1 }], shippingAddress: ADDRESS },
    { authorization: 'Bearer ' + token, 'Idempotency-Key': randomUUID() });
  const body = await res.json();
  return { status: res.status, code: body.code, id: body.id };
}));
const ms = Math.round(performance.now() - t0);

const tally = {};
for (const r of results) {
  const k = `${r.status} ${r.code ?? 'CREATED'}`;
  tally[k] = (tally[k] ?? 0) + 1;
}
const after = (await (await fetch(`${G}/inventory/availability?skuIds=${FLASH}`)).json())[0].available;
console.log(`Xong trong ${ms} ms. Kết quả:`, tally);
console.log(`Khả dụng sau: ${after}`);
const winners = results.filter((r) => r.status === 201).map((r) => r.id);
console.log(`WINNERS=${winners.join(',')}`);
