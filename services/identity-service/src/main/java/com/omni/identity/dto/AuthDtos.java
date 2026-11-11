package com.omni.identity.dto;

import com.omni.identity.dto.UserDtos.UserResponse;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** Request/response của /api/v1/auth. */
public final class AuthDtos {

    /** Mật khẩu: 8–72 ký tự (giới hạn BCrypt), có cả chữ và số. */
    public static final String PASSWORD_REGEX = "^(?=.*[A-Za-z])(?=.*\\d).{8,72}$";
    public static final String PASSWORD_MESSAGE = "Mật khẩu 8–72 ký tự, gồm cả chữ và số";
    public static final String PHONE_REGEX = "^(0|\\+84)\\d{9,10}$";

    private AuthDtos() {
    }

    public record RegisterRequest(
            @NotBlank @Email @Size(max = 255) String email,
            @NotBlank @Pattern(regexp = PASSWORD_REGEX, message = PASSWORD_MESSAGE) String password,
            @NotBlank @Size(max = 150) String fullName,
            @Pattern(regexp = PHONE_REGEX, message = "Số điện thoại không hợp lệ") String phone) {

        /** Chuẩn hóa email TRƯỚC khi validate: "  A@B.VN " → "a@b.vn". */
        public RegisterRequest {
            email = normalizeEmail(email);
        }
    }

    public record LoginRequest(
            @NotBlank @Email String email,
            @NotBlank @Size(max = 72) String password) {

        public LoginRequest {
            email = normalizeEmail(email);
        }
    }

    static String normalizeEmail(String email) {
        return email == null ? null : email.trim().toLowerCase(java.util.Locale.ROOT);
    }

    public record RefreshRequest(@NotBlank @Size(max = 100) String refreshToken) {
    }

    public record TokenResponse(
            String accessToken,
            String refreshToken,
            String tokenType,
            long expiresIn,
            UserResponse user) {
    }

    /** FR-IAM-013: yêu cầu link đặt lại mật khẩu. */
    public record ForgotPasswordRequest(@NotBlank @Email @Size(max = 255) String email) {

        public ForgotPasswordRequest {
            email = normalizeEmail(email);
        }
    }

    public record ResetPasswordRequest(
            @NotBlank @Size(max = 100) String token,
            @NotBlank @Pattern(regexp = PASSWORD_REGEX, message = PASSWORD_MESSAGE) String newPassword) {
    }
}
