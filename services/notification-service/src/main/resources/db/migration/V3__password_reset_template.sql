-- =====================================================================
-- notification_db  |  V3__password_reset_template.sql
-- Mẫu email đặt lại mật khẩu (FR-IAM-013) cho event user.password-reset-requested.
-- Body đã gửi xong được xóa khỏi notification_logs (link chứa token dùng 1 lần — không lưu lâu).
-- =====================================================================
INSERT INTO notification_templates (type, channel, subject, body) VALUES
('PASSWORD_RESET', 'EMAIL', 'Đặt lại mật khẩu Omni Shop',
 'Xin chào {{fullName}}, chúng tôi nhận được yêu cầu đặt lại mật khẩu cho tài khoản của bạn.
Mở link sau để đặt mật khẩu mới (hết hạn lúc {{expiresAt}}, chỉ dùng được 1 lần):
{{resetUrl}}
Nếu bạn không yêu cầu, hãy bỏ qua email này — mật khẩu hiện tại vẫn giữ nguyên.');
