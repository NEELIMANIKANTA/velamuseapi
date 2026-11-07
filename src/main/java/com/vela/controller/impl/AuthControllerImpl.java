package com.vela.controller.impl;

import com.vela.controller.AuthController;
import com.vela.entity.AuditCategory;
import com.vela.entity.AuditOperationType;
import com.vela.entity.Role;
import com.vela.model.request.LoginRequest;
import com.vela.model.request.OAuthLoginRequest;
import com.vela.model.request.RegisterRequest;
import com.vela.model.request.SwitchRoleRequest;
import com.vela.model.response.ApiResponse;
import com.vela.model.response.AuthResponse;
import com.vela.model.response.UserDeviceListResponse;
import com.vela.model.response.UserResponse;
import com.vela.security.AccessRules;
import com.vela.service.AuditLogService;
import com.vela.service.AuthService;
import com.vela.service.UserDeviceService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.RestController;

import java.util.Set;

@RestController
@RequiredArgsConstructor
public class AuthControllerImpl implements AuthController {

    private final AuthService authService;
    private final UserDeviceService userDeviceService;
    private final AuditLogService auditLogService;
    private final AccessRules accessRules;

    @Override
    public ResponseEntity<ApiResponse<AuthResponse>> login(@Valid LoginRequest request) {
        AuthResponse response = authService.login(request);
        try {
            Long userId = response.getUser() != null ? response.getUser().getUserId() : null;
            String email = response.getUser() != null ? response.getUser().getEmail() : request.getEmail();
            String name = response.getUser() != null ? response.getUser().getFullName() : null;
            String role = (response.getUser() != null && response.getUser().getActiveRole() != null)
                    ? response.getUser().getActiveRole().name() : null;
            String device = request.getDeviceName() != null ? request.getDeviceName() : request.getDeviceModel();
            auditLogService.log(
                    AuditOperationType.AUTH,
                    AuditCategory.AUTHENTICATION,
                    "USER_LOGIN_SUCCESS",
                    "User logged in successfully via credentials: " + email,
                    userId,
                    email,
                    name,
                    role,
                    "User",
                    userId != null ? userId.toString() : null,
                    name,
                    null,
                    device,
                    "Authenticated via email/password credentials.",
                    true
            );
        } catch (Exception ignored) {}
        return ResponseEntity.ok(ApiResponse.ok(response, "Login successful"));
    }

    @Override
    public ResponseEntity<ApiResponse<AuthResponse>> register(@Valid RegisterRequest request) {
        AuthResponse response = authService.register(request);
        try {
            Long userId = response.getUser() != null ? response.getUser().getUserId() : null;
            String email = response.getUser() != null ? response.getUser().getEmail() : request.getEmail();
            String name = response.getUser() != null ? response.getUser().getFullName() : request.getFullName();
            String device = request.getDeviceName() != null ? request.getDeviceName() : request.getDeviceModel();
            auditLogService.log(
                    AuditOperationType.CREATE,
                    AuditCategory.USER_MANAGEMENT,
                    "USER_SELF_REGISTERED",
                    "New user registered an account: " + email,
                    userId,
                    email,
                    name,
                    "ROLE_CLIENT",
                    "User",
                    userId != null ? userId.toString() : null,
                    name,
                    null,
                    device,
                    "Self-registration via registration screen.",
                    true
            );
        } catch (Exception ignored) {}
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.ok(response, "Registration successful"));
    }

    @Override
    public ResponseEntity<ApiResponse<AuthResponse>> oauthLogin(@Valid OAuthLoginRequest request) {
        AuthResponse response = authService.loginOAuth(request);
        try {
            Long userId = response.getUser() != null ? response.getUser().getUserId() : null;
            String email = response.getUser() != null ? response.getUser().getEmail() : null;
            String name = response.getUser() != null ? response.getUser().getFullName() : null;
            String role = (response.getUser() != null && response.getUser().getActiveRole() != null)
                    ? response.getUser().getActiveRole().name() : null;
            String device = request.getDeviceName() != null ? request.getDeviceName() : request.getDeviceModel();
            auditLogService.log(
                    AuditOperationType.AUTH,
                    AuditCategory.AUTHENTICATION,
                    "OAUTH_LOGIN_SUCCESS",
                    "User logged in via Google OAuth: " + email,
                    userId,
                    email,
                    name,
                    role,
                    "User",
                    userId != null ? userId.toString() : null,
                    name,
                    null,
                    device,
                    "Authenticated via Google OAuth handshake.",
                    true
            );
        } catch (Exception ignored) {}
        return ResponseEntity.ok(ApiResponse.ok(response, "OAuth authentication successful"));
    }

    @Override
    public ResponseEntity<ApiResponse<AuthResponse>> switchRole(Authentication authentication,
                                                                @Valid SwitchRoleRequest request) {
        if (authentication == null || !authentication.isAuthenticated()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(ApiResponse.error("Not authenticated"));
        }
        AuthResponse response = authService.switchActiveRole(authentication.getName(), request);
        try {
            Long userId = response.getUser() != null ? response.getUser().getUserId() : null;
            String email = response.getUser() != null ? response.getUser().getEmail() : authentication.getName();
            String name = response.getUser() != null ? response.getUser().getFullName() : null;
            String targetRoleStr = request.getTargetRole() != null ? request.getTargetRole().name() : null;
            auditLogService.log(
                    AuditOperationType.SECURITY,
                    AuditCategory.PERSONA_SWITCH,
                    "PERSONA_SWITCHED",
                    "User switched active workspace persona to " + targetRoleStr,
                    userId,
                    email,
                    name,
                    targetRoleStr,
                    "User",
                    userId != null ? userId.toString() : null,
                    name,
                    null,
                    null,
                    "Active persona changed to " + targetRoleStr,
                    true
            );
        } catch (Exception ignored) {}
        return ResponseEntity.ok(ApiResponse.ok(response, "Active role switched to " + request.getTargetRole()));
    }

    @Override
    public ResponseEntity<ApiResponse<UserResponse>> assignRoles(Long userId, Set<Role> roles) {
        // Managers: only users in their salon, only client / student / stylist. Admin: anything.
        accessRules.requireCanManage(userId);
        accessRules.requireAssignable(roles);
        UserResponse response = authService.assignRolesToUser(userId, roles);
        try {
            auditLogService.log(
                    AuditOperationType.UPDATE,
                    AuditCategory.USER_MANAGEMENT,
                    "USER_ROLES_ASSIGNED",
                    "Assigned roles " + roles + " to user ID #" + userId,
                    null,
                    null,
                    null,
                    "ROLE_ADMIN",
                    "User",
                    userId != null ? userId.toString() : null,
                    response.getFullName(),
                    null,
                    null,
                    "Updated assigned role set: " + roles,
                    true
            );
        } catch (Exception ignored) {}
        return ResponseEntity.ok(ApiResponse.ok(response, "Roles assigned successfully"));
    }

    @Override
    public ResponseEntity<ApiResponse<UserResponse>> getMe(Authentication authentication) {
        if (authentication == null || !authentication.isAuthenticated()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(ApiResponse.error("Not authenticated"));
        }
        UserResponse response = authService.getCurrentUserProfile(authentication.getName());
        return ResponseEntity.ok(ApiResponse.ok(response, "Profile retrieved successfully"));
    }

    @Override
    public ResponseEntity<ApiResponse<UserDeviceListResponse>> getMyDevices(Authentication authentication) {
        if (authentication == null || !authentication.isAuthenticated()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(ApiResponse.error("Not authenticated"));
        }
        UserDeviceListResponse response = userDeviceService.getMyDevices(authentication.getName());
        return ResponseEntity.ok(ApiResponse.ok(response, "Devices retrieved successfully"));
    }

    @Override
    public ResponseEntity<ApiResponse<UserDeviceListResponse>> getUserDevices(Long userId) {
        accessRules.requireCanView(userId);
        UserDeviceListResponse response = userDeviceService.getUserDevices(userId);
        return ResponseEntity.ok(ApiResponse.ok(response, "User devices retrieved successfully"));
    }

    @Override
    public ResponseEntity<ApiResponse<String>> deactivateDevice(Authentication authentication, Long deviceId) {
        if (authentication == null || !authentication.isAuthenticated()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(ApiResponse.error("Not authenticated"));
        }
        userDeviceService.deactivateDevice(authentication.getName(), deviceId);
        try {
            auditLogService.log(
                    AuditOperationType.DELETE,
                    AuditCategory.AUTHENTICATION,
                    "DEVICE_DEACTIVATED",
                    "Device ID #" + deviceId + " deactivated for user: " + authentication.getName(),
                    null,
                    authentication.getName(),
                    null,
                    null,
                    "UserDevice",
                    deviceId != null ? deviceId.toString() : null,
                    null,
                    null,
                    null,
                    "Revoked session authorization for device ID #" + deviceId,
                    true
            );
        } catch (Exception ignored) {}
        return ResponseEntity.ok(ApiResponse.ok("Device deactivated successfully", "Success"));
    }
}
