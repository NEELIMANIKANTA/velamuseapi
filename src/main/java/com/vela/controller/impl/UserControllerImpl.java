package com.vela.controller.impl;

import com.vela.controller.UserController;
import com.vela.entity.AuditCategory;
import com.vela.entity.AuditOperationType;
import com.vela.model.request.UserCreateRequest;
import com.vela.model.request.UserUpdateRequest;
import com.vela.model.response.ApiResponse;
import com.vela.model.response.RoleOptionResponse;
import com.vela.model.response.UserPageResponse;
import com.vela.model.response.UserResponse;
import com.vela.security.UserPrincipal;
import com.vela.service.AuditLogService;
import com.vela.service.UserService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;

@Slf4j
@RestController
@RequiredArgsConstructor
public class UserControllerImpl implements UserController {

    private final UserService userService;
    private final AuditLogService auditLogService;

    @Override
    public ResponseEntity<ApiResponse<UserPageResponse>> getUsers(int page, int size, String search, String role) {
        UserPageResponse response = userService.getUsers(page, size, search, role);
        return ResponseEntity.ok(ApiResponse.ok(response, "Users retrieved successfully"));
    }

    @Override
    public ResponseEntity<ApiResponse<UserResponse>> getUserById(Long userId) {
        UserResponse response = userService.getUserById(userId);
        return ResponseEntity.ok(ApiResponse.ok(response, "User details retrieved successfully"));
    }

    @Override
    public ResponseEntity<ApiResponse<UserResponse>> createUser(@Valid UserCreateRequest request) {
        UserResponse response = userService.createUser(request);
        try {
            auditLogService.log(
                    AuditOperationType.CREATE,
                    AuditCategory.USER_MANAGEMENT,
                    "USER_CREATED",
                    "Administrator created user: " + response.getFullName() + " (" + response.getEmail() + ")",
                    null,
                    null,
                    null,
                    "ROLE_ADMIN",
                    "User",
                    response.getUserId() != null ? response.getUserId().toString() : null,
                    response.getFullName(),
                    null,
                    "Initial assigned roles: " + response.getRoles(),
                    true
            );
        } catch (Exception ignored) {}
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.ok(response, "User created successfully"));
    }

    @Override
    public ResponseEntity<ApiResponse<UserResponse>> updateUser(Long userId, @Valid UserUpdateRequest request) {
        UserResponse response = userService.updateUser(userId, request);
        try {
            auditLogService.log(
                    AuditOperationType.UPDATE,
                    AuditCategory.USER_MANAGEMENT,
                    "USER_UPDATED",
                    "Updated user details for: " + response.getFullName() + " (ID #" + userId + ")",
                    null,
                    null,
                    null,
                    "ROLE_ADMIN",
                    "User",
                    userId != null ? userId.toString() : null,
                    response.getFullName(),
                    null,
                    "Updated phone: " + response.getPhone() + ", roles: " + response.getRoles(),
                    true
            );
        } catch (Exception ignored) {}
        return ResponseEntity.ok(ApiResponse.ok(response, "User updated successfully"));
    }

    @Override
    public ResponseEntity<ApiResponse<String>> deleteUser(Long userId) {
        userService.deleteUser(userId);
        try {
            auditLogService.log(
                    AuditOperationType.DELETE,
                    AuditCategory.USER_MANAGEMENT,
                    "USER_DEACTIVATED",
                    "Administrator deactivated user ID #" + userId,
                    null,
                    null,
                    null,
                    "ROLE_ADMIN",
                    "User",
                    userId != null ? userId.toString() : null,
                    null,
                    null,
                    "Set user active status to false.",
                    true
            );
        } catch (Exception ignored) {}
        return ResponseEntity.ok(ApiResponse.ok("User deactivated successfully", "Success"));
    }

    @Override
    public ResponseEntity<ApiResponse<UserResponse>> toggleStatus(Long userId) {
        UserResponse response = userService.toggleUserStatus(userId);
        try {
            String statusStr = response.isActive() ? "ACTIVE" : "INACTIVE";
            auditLogService.log(
                    response.isActive() ? AuditOperationType.UPDATE : AuditOperationType.DELETE,
                    AuditCategory.USER_MANAGEMENT,
                    "USER_STATUS_TOGGLED",
                    "User ID #" + userId + " (" + response.getFullName() + ") status toggled to " + statusStr,
                    null,
                    null,
                    null,
                    "ROLE_ADMIN",
                    "User",
                    userId != null ? userId.toString() : null,
                    response.getFullName(),
                    null,
                    "Active status is now: " + response.isActive(),
                    true
            );
        } catch (Exception ignored) {}
        return ResponseEntity.ok(ApiResponse.ok(response, "User status updated successfully"));
    }

    @Override
    public ResponseEntity<ApiResponse<List<RoleOptionResponse>>> getAvailableRoles() {
        List<RoleOptionResponse> roles = userService.getAvailableRoles();
        return ResponseEntity.ok(ApiResponse.ok(roles, "Available roles retrieved successfully"));
    }

    @Override
    public ResponseEntity<ApiResponse<UserResponse>> uploadAvatar(
            Long userId,
            MultipartFile file,
            UserPrincipal principal
    ) {
        UserResponse response = userService.uploadAvatar(userId, file, principal);
        try {
            String roleStr = response.getActiveRole() != null ? response.getActiveRole().name() : null;
            auditLogService.log(
                    AuditOperationType.UPDATE,
                    AuditCategory.USER_MANAGEMENT,
                    "USER_AVATAR_UPLOADED",
                    "Updated profile avatar for user: " + response.getFullName() + " (ID #" + userId + ")",
                    userId,
                    response.getEmail(),
                    response.getFullName(),
                    roleStr,
                    "User",
                    userId != null ? userId.toString() : null,
                    response.getFullName(),
                    null,
                    "Avatar image uploaded.",
                    true
            );
        } catch (Exception ignored) {}
        return ResponseEntity.ok(ApiResponse.ok(response, "Profile avatar updated successfully"));
    }

    @Override
    public ResponseEntity<ApiResponse<UserResponse>> deleteAvatar(
            Long userId,
            UserPrincipal principal
    ) {
        UserResponse response = userService.removeAvatar(userId, principal);
        try {
            String roleStr = response.getActiveRole() != null ? response.getActiveRole().name() : null;
            auditLogService.log(
                    AuditOperationType.DELETE,
                    AuditCategory.USER_MANAGEMENT,
                    "USER_AVATAR_REMOVED",
                    "Removed profile avatar for user: " + response.getFullName() + " (ID #" + userId + ")",
                    userId,
                    response.getEmail(),
                    response.getFullName(),
                    roleStr,
                    "User",
                    userId != null ? userId.toString() : null,
                    response.getFullName(),
                    null,
                    "Avatar image removed.",
                    true
            );
        } catch (Exception ignored) {}
        return ResponseEntity.ok(ApiResponse.ok(response, "Profile avatar removed successfully"));
    }
}
