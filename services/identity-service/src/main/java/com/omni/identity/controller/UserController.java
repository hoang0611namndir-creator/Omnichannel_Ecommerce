package com.omni.identity.controller;


import com.omni.identity.service.UserService;
import com.omni.common.api.PageResponse;
import com.omni.common.security.AuthUser;
import com.omni.identity.dto.UserDtos.AssignRolesRequest;
import com.omni.identity.dto.UserDtos.ChangePasswordRequest;
import com.omni.identity.dto.UserDtos.UpdateProfileRequest;
import com.omni.identity.dto.UserDtos.UserResponse;
import com.omni.identity.util.ClientInfo;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;
import java.util.UUID;

/** /users/me/** cho mọi người dùng đăng nhập; /users/** còn lại chỉ ADMIN (xem SecurityConfig). */
@RestController
@RequestMapping("/api/v1/users")
public class UserController {

    private final UserService userService;

    public UserController(UserService userService) {
        this.userService = userService;
    }

    @GetMapping("/me")
    public UserResponse me() {
        return userService.get(AuthUser.current().id());
    }

    @PatchMapping("/me")
    public UserResponse updateMe(@Valid @RequestBody UpdateProfileRequest req) {
        return userService.updateProfile(AuthUser.current().id(), req);
    }

    @PutMapping("/me/password")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void changePassword(@Valid @RequestBody ChangePasswordRequest req, HttpServletRequest http) {
        userService.changePassword(AuthUser.current().id(), req, ClientInfo.from(http).ipAddress());
    }

    /**
     * FR-IAM-012: "Đăng xuất mọi thiết bị" — thu hồi toàn bộ refresh token của mình.
     * Access token đang dùng vẫn sống tối đa 15 phút (JWT stateless) rồi không refresh được nữa.
     */
    @PostMapping("/me/sessions/revoke")
    public Map<String, Integer> revokeMySessions(HttpServletRequest http) {
        UUID me = AuthUser.current().id();
        return Map.of("revokedSessions", userService.revokeSessions(me, me, ClientInfo.from(http).ipAddress()));
    }

    // ---------------------------------------------------------------- ADMIN

    @GetMapping
    public PageResponse<UserResponse> search(@RequestParam(required = false) String q,
                                             @RequestParam(defaultValue = "0") @Min(0) int page,
                                             @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return userService.search(q, page, size);
    }

    @GetMapping("/{id}")
    public UserResponse get(@PathVariable UUID id) {
        return userService.get(id);
    }

    @PutMapping("/{id}/roles")
    public UserResponse assignRoles(@PathVariable UUID id, @Valid @RequestBody AssignRolesRequest req,
                                    HttpServletRequest http) {
        return userService.assignRoles(AuthUser.current().id(), id, req.roles(), ClientInfo.from(http).ipAddress());
    }

    /** ADMIN thu hồi mọi phiên của một user khi có rủi ro (FR-IAM-012), có audit. */
    @PostMapping("/{id}/sessions/revoke")
    public Map<String, Integer> revokeSessions(@PathVariable UUID id, HttpServletRequest http) {
        return Map.of("revokedSessions",
                userService.revokeSessions(AuthUser.current().id(), id, ClientInfo.from(http).ipAddress()));
    }
}
