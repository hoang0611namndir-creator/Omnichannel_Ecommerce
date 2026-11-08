package com.omni.identity.user;

import com.omni.common.api.PageResponse;
import com.omni.common.security.AuthUser;
import com.omni.identity.user.UserDtos.AssignRolesRequest;
import com.omni.identity.user.UserDtos.ChangePasswordRequest;
import com.omni.identity.user.UserDtos.UpdateProfileRequest;
import com.omni.identity.user.UserDtos.UserResponse;
import com.omni.identity.web.ClientInfo;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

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
}
