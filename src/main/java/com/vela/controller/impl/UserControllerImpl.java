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
import com.vela.security.AccessRules;
import com.vela.security.UserPrincipal;
import com.vela.service.AuditLogService;
import org.springframework.security.access.AccessDeniedException;
import com.vela.service.UserService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;
import java.util.Objects;
import java.util.Set;

@Slf4j
@RestController
@RequiredArgsConstructor
public class UserControllerImpl implements UserController {

    private final UserService userService;
    private final AuditLogService auditLogService;
    private final AccessRules accessRules;

    @Override
    public ResponseEntity<ApiResponse<UserPageResponse>> getUsers(int page, int size, String search, String role) {
        // Managers only see their own salon; admins see everyone.
        UserPageResponse response = userService.getUsers(page, size, search, role, accessRules.salonScope());
        return ResponseEntity.ok(ApiResponse.ok(response, "Users retrieved successfully"));
    }

    @Override
    public ResponseEntity<ApiResponse<UserResponse>> getUserById(Long userId) {
        accessRules.requireCanView(userId);
        UserResponse response = userService.getUserById(userId);
        return ResponseEntity.ok(ApiResponse.ok(response, "User details retrieved successfully"));
    }

    @Override
    public ResponseEntity<ApiResponse<UserResponse>> createUser(@Valid UserCreateRequest request) {
        Long scope = accessRules.salonScope();
        if (scope != null) {
            // Managers create users in their own salon, with client / student / stylist roles only.
            if (request.getSalonId() != null && !scope.equals(request.getSalonId())) {
                throw new AccessDeniedException("You can only add users to your own salon");
            }
            request.setSalonId(scope);
        }
        accessRules.requireAssignable(AccessRules.requestedRoles(request.getRole(), request.getRoles()));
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
        UserPrincipal me = accessRules.current();
        if (AccessRules.isAdmin(me)) {
            if (Objects.equals(me.getUserId(), userId) && Boolean.FALSE.equals(request.getActive())) {
                throw new AccessDeniedException("You can't deactivate your own account");
            }
        } else if (Objects.equals(me.getUserId(), userId)) {
            // Editing yourself: profile fields only. Roles, salon and status must stay as they are.
            UserResponse current = userService.getUserById(userId);
            boolean rolesChanged = request.getRoles() != null && !request.getRoles().equals(current.getRoles());
            boolean activeRoleChanged = request.getActiveRole() != null && request.getActiveRole() != current.getActiveRole();
            boolean salonChanged = request.getSalonId() != null && !request.getSalonId().equals(me.getSalonId());
            boolean statusChanged = (request.getActive() != null && request.getActive() != current.isActive())
                    || (request.getVerified() != null && request.getVerified() != current.isVerified());
            if (rolesChanged || activeRoleChanged || salonChanged || statusChanged) {
                throw new AccessDeniedException("Ask an admin to change your own role, salon or account status");
            }
        } else {
            accessRules.requireCanManage(userId);
            accessRules.requireAssignable(request.getRoles());
            if (request.getActiveRole() != null) accessRules.requireAssignable(Set.of(request.getActiveRole()));
            if (request.getSalonId() != null) accessRules.requireSalonAccess(request.getSalonId());
        }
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
        accessRules.requireNotSelf(userId, "delete");
        accessRules.requireCanManage(userId);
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
        accessRules.requireNotSelf(userId, "deactivate");
        accessRules.requireCanManage(userId);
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
