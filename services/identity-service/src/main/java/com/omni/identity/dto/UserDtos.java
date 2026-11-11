package com.omni.identity.dto;


import com.omni.identity.entity.User;
import com.omni.identity.entity.UserStatus;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.util.Set;
import java.util.UUID;

public final class UserDtos {

    private UserDtos() {
    }

    public record UserResponse(
            UUID id,
            String email,
            String phone,
            String fullName,
            UserStatus status,
            Set<String> roles,
            Instant createdAt) {

        public static UserResponse of(User user, Set<String> roles) {
            return new UserResponse(user.getId(), user.getEmail(), user.getPhone(), user.getFullName(),
                    user.getStatus(), roles, user.getCreatedAt());
        }
    }

    /** Chỉ cập nhật field khác null. */
    public record UpdateProfileRequest(
            @Size(min = 1, max = 150) String fullName,
            @Pattern(regexp = AuthDtos.PHONE_REGEX, message = "Số điện thoại không hợp lệ") String phone) {
    }

    public record ChangePasswordRequest(
            @NotBlank String currentPassword,
            @NotBlank @Pattern(regexp = AuthDtos.PASSWORD_REGEX, message = AuthDtos.PASSWORD_MESSAGE)
            String newPassword) {
    }

    public record AssignRolesRequest(@NotEmpty Set<@NotBlank String> roles) {
    }
}
