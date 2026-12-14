package com.vela.controller;

import com.vela.entity.Role;
import com.vela.model.request.LoginRequest;
import com.vela.model.request.OAuthLoginRequest;
import com.vela.model.request.RegisterRequest;
import com.vela.model.request.SwitchRoleRequest;
import com.vela.model.response.ApiResponse;
import com.vela.model.response.AuthResponse;
import com.vela.model.response.UserDeviceListResponse;
import com.vela.model.response.UserResponse;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.Set;

@RequestMapping("/api/v1/auth")
public interface AuthController {

    @PostMapping("/login")
    ResponseEntity<ApiResponse<AuthResponse>> login(@Valid @RequestBody LoginRequest request);

    @PostMapping("/register")
    ResponseEntity<ApiResponse<AuthResponse>> register(@Valid @RequestBody RegisterRequest request);

    @PostMapping({"/oauth", "/oauth/signup", "/oauth/register"})
    ResponseEntity<ApiResponse<AuthResponse>> oauthLogin(@Valid @RequestBody OAuthLoginRequest request);

    @PostMapping("/switch-role")
    ResponseEntity<ApiResponse<AuthResponse>> switchRole(Authentication authentication,
                                                         @Valid @RequestBody SwitchRoleRequest request);

    @PostMapping("/users/{userId}/roles")
    @PreAuthorize("hasAuthority('ROLE_ADMIN') or hasAuthority('PERM_TEAM_MANAGE')")
    ResponseEntity<ApiResponse<UserResponse>> assignRoles(@PathVariable("userId") Long userId,
                                                          @RequestBody Set<Role> roles);

    @GetMapping("/me")
    ResponseEntity<ApiResponse<UserResponse>> getMe(Authentication authentication);

    @GetMapping("/devices")
    ResponseEntity<ApiResponse<UserDeviceListResponse>> getMyDevices(Authentication authentication);

    @GetMapping("/users/{userId}/devices")
    @PreAuthorize("hasAuthority('ROLE_ADMIN') or hasAuthority('PERM_TEAM_MANAGE')")
    ResponseEntity<ApiResponse<UserDeviceListResponse>> getUserDevices(@PathVariable("userId") Long userId);

    @PostMapping("/devices/{deviceId}/deactivate")
    ResponseEntity<ApiResponse<String>> deactivateDevice(Authentication authentication, @PathVariable("deviceId") Long deviceId);
}
