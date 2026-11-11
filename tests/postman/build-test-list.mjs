// Sinh DANH_SACH_TEST_CASE.md từ Omni.postman_collection.json (để danh sách luôn khớp collection).
// Chạy: node tests/postman/build-test-list.mjs
import { readFileSync, writeFileSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';

const DIR = dirname(fileURLToPath(import.meta.url));
const col = JSON.parse(readFileSync(join(DIR, 'Omni.postman_collection.json'), 'utf8'));

const authLabel = (req) => {
  if (!req.auth) return 'Khách A';
  if (req.auth.type === 'noauth') return '—';
  const v = req.auth.bearer?.[0]?.value ?? '';
  return v.includes('adminToken') ? 'Admin' : v.includes('otherToken') ? 'Khách B' : 'Khách A';
};
const esc = (s) => String(s).replace(/\|/g, '\\|').replace(/\n/g, ' ');
const compact = (raw) => {
  try { return JSON.stringify(JSON.parse(raw)); } catch { return raw.replace(/\s+/g, ' ').trim(); }
};
/** Rút "kết quả mong đợi" từ các dòng pm.test("...") trong script. */
const expectations = (item) => {
  const exec = (item.event ?? []).filter((e) => e.listen === 'test').flatMap((e) => e.script.exec);
  return exec.map((l) => l.match(/pm\.test\("([^"]+)"/)?.[1]).filter(Boolean);
};

let n = 0;
const lines = [
  '# Danh sách test case Postman — Omni E-commerce',
  '',
  '> Sinh tự động từ `Omni.postman_collection.json` bằng `node tests/postman/build-test-list.mjs`. Chạy bằng Newman.',
  '',
  '- `{{baseUrl}}` = `http://localhost:8080/api/v1` (environment **Omni Local**).',
  '- Cột **Token**: `—` = không cần token; *Khách A* = `{{token}}`; *Khách B* = `{{otherToken}}`; *Admin* = `{{adminToken}}`.',
  '- Biến `{{orderId}}`, `{{paymentId}}`... do test case trước tự lưu → chạy theo thứ tự thư mục **00 → 10**.',
  '- Test case tên **[Lỗi]** mong đợi hệ thống trả lỗi — PASS khi đúng mã HTTP và `code`.',
  '- Request có ⏱ chờ 1–3 s trước khi gửi (đợi event đi qua RabbitMQ).',
  '',
  '## Mục lục',
  ...col.item.map((f) => `- [${f.name}](#${f.name.toLowerCase().replace(/[^\p{L}\p{N} -]/gu, '').trim().replace(/ /g, '-')})`),
  '',
];

for (const f of col.item) {
  lines.push(`## ${f.name}`, '', f.description ? `${f.description}\n` : '',
    '| # | Test case | Method | URL | Token | Body / Header | Mong đợi |',
    '|---|---|---|---|---|---|---|');
  for (const it of f.item) {
    n++;
    const r = it.request;
    const url = r.url.replace('{{baseUrl}}', '');
    const headers = (r.header ?? []).filter((h) => h.key !== 'Content-Type').map((h) => `Header \`${h.key}: ${h.value}\``);
    const body = r.body?.raw ? [`\`${esc(compact(r.body.raw))}\``] : [];
    const waits = (it.event ?? []).some((e) => e.listen === 'prerequest' && e.script.exec.some((l) => l.includes('setTimeout')));
    lines.push(`| ${n} | ${esc(it.name)}${waits ? ' ⏱' : ''} | ${r.method} | \`${esc(url)}\` | ${authLabel(r)} | ${[...headers, ...body].join('<br>') || '—'} | ${esc(expectations(it).join('; '))} |`);
  }
  lines.push('');
}

lines.push('## Tài khoản & dữ liệu mẫu dùng trong test', '',
  '| | Giá trị |', '|---|---|',
  '| Admin | `admin@omni.local` / `Admin@123` |',
  '| Mật khẩu khách test | `Matkhau123` (biến `{{password}}`) |',
  '| SKU tai nghe B2 (kho 1000, tối đa 5/đơn) | `d0000000-0000-0000-0000-000000000041` |',
  '| SKU áo thun trắng M | `d0000000-0000-0000-0000-000000000011` |',
  '| SKU điện thoại X1 (tối đa 2/đơn) | `d0000000-0000-0000-0000-000000000031` |',
  '| SKU đồng hồ flash sale (kho 1 — UC-05) | `d0000000-0000-0000-0000-000000000101` |',
  '| Danh mục Thời trang / Phụ kiện | `a0000000-0000-0000-0000-000000000001` / `a0000000-0000-0000-0000-000000000006` |',
  '| Thương hiệu TechViet | `b0000000-0000-0000-0000-000000000002` |',
  '');

writeFileSync(join(DIR, 'DANH_SACH_TEST_CASE.md'), lines.join('\n'));
console.log(`Đã ghi DANH_SACH_TEST_CASE.md: ${n} test case`);
