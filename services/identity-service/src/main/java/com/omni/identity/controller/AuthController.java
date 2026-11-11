package com.omni.identity.controller;


import com.omni.identity.service.AuthService;
import com.omni.identity.service.PasswordResetService;
import com.omni.identity.dto.AuthDtos.ForgotPasswordRequest;
import com.omni.identity.dto.AuthDtos.ResetPasswordRequest;
import java.util.Map;
import com.omni.identity.dto.AuthDtos.LoginRequest;
import com.omni.identity.dto.AuthDtos.RefreshRequest;
import com.omni.identity.dto.AuthDtos.RegisterRequest;
import com.omni.identity.dto.AuthDtos.TokenResponse;
import com.omni.identity.dto.UserDtos.UserResponse;
import com.omni.identity.util.ClientInfo;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/auth")
public class AuthController {

    private final AuthService authService;
    private final PasswordResetService passwordReset;

    public AuthController(AuthService authService, PasswordResetService passwordReset) {
        this.passwordReset = passwordReset;
        this.authService = authService;
    }

    @PostMapping("/register")
    @ResponseStatus(HttpStatus.CREATED)
    public UserResponse register(@Valid @RequestBody RegisterRequest req, HttpServletRequest http) {
        return authService.register(req, ClientInfo.from(http));
    }

    @PostMapping("/login")
    public TokenResponse login(@Valid @RequestBody LoginRequest req, HttpServletRequest http) {
        return authService.login(req, ClientInfo.from(http));
    }

    @PostMapping("/refresh")
    public TokenResponse refresh(@Valid @RequestBody RefreshRequest req, HttpServletRequest http) {
        return authService.refresh(req.refreshToken(), ClientInfo.from(http));
    }

    @PostMapping("/logout")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void logout(@Valid @RequestBody RefreshRequest req) {
        authService.logout(req.refreshToken());
    }

    /**
     * FR-IAM-013. Luôn trả 202 cùng một thông báo dù email có tồn tại hay không (chống dò email).
     * Email chứa link đặt lại (hết hạn sau 30 phút, dùng 1 lần) do Notification gửi.
     */
    @PostMapping("/forgot-password")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public Map<String, String> forgotPassword(@Valid @RequestBody ForgotPasswordRequest req, HttpServletRequest http) {
        passwordReset.forgot(req.email(), ClientInfo.from(http).ipAddress());
        return Map.of("message", "Nếu email đã đăng ký, hướng dẫn đặt lại mật khẩu sẽ được gửi tới hộp thư");
    }

    /** Đặt mật khẩu mới bằng token trong email → đăng xuất mọi thiết bị. */
    @PostMapping("/reset-password")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void resetPassword(@Valid @RequestBody ResetPasswordRequest req, HttpServletRequest http) {
        passwordReset.reset(req.token(), req.newPassword(), ClientInfo.from(http).ipAddress());
    }
}
