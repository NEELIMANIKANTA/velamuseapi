package com.vela.controller;

import com.vela.model.request.UserCreateRequest;
import com.vela.model.request.UserUpdateRequest;
import com.vela.model.response.ApiResponse;
import com.vela.model.response.RoleOptionResponse;
import com.vela.model.response.UserPageResponse;
import com.vela.model.response.UserResponse;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RequestMapping("/api/v1/users")
public interface UserController {

    @GetMapping
    @PreAuthorize("hasAuthority('ROLE_ADMIN') or hasAuthority('ROLE_MANAGER') or hasRole('ADMIN') or hasRole('MANAGER')")
    ResponseEntity<ApiResponse<UserPageResponse>> getUsers(
            @RequestParam(name = "page", defaultValue = "0") int page,
            @RequestParam(name = "size", defaultValue = "10") int size,
            @RequestParam(name = "search", required = false) String search,
            @RequestParam(name = "role", required = false) String role
    );

    @GetMapping("/{userId}")
    @PreAuthorize("hasAuthority('ROLE_ADMIN') or hasAuthority('ROLE_MANAGER') or hasRole('ADMIN') or hasRole('MANAGER')")
    ResponseEntity<ApiResponse<UserResponse>> getUserById(@PathVariable("userId") Long userId);

    @PostMapping
    @PreAuthorize("hasAuthority('ROLE_ADMIN') or hasAuthority('ROLE_MANAGER') or hasRole('ADMIN') or hasRole('MANAGER')")
    ResponseEntity<ApiResponse<UserResponse>> createUser(@Valid @RequestBody UserCreateRequest request);

    @PutMapping("/{userId}")
    @PreAuthorize("hasAuthority('ROLE_ADMIN') or hasAuthority('ROLE_MANAGER') or hasRole('ADMIN') or hasRole('MANAGER')")
    ResponseEntity<ApiResponse<UserResponse>> updateUser(
            @PathVariable("userId") Long userId,
            @Valid @RequestBody UserUpdateRequest request
    );

    @DeleteMapping("/{userId}")
    @PreAuthorize("hasAuthority('ROLE_ADMIN') or hasAuthority('ROLE_MANAGER') or hasRole('ADMIN') or hasRole('MANAGER')")
    ResponseEntity<ApiResponse<String>> deleteUser(@PathVariable("userId") Long userId);

    @PatchMapping("/{userId}/toggle-status")
    @PreAuthorize("hasAuthority('ROLE_ADMIN') or hasAuthority('ROLE_MANAGER') or hasRole('ADMIN') or hasRole('MANAGER')")
    ResponseEntity<ApiResponse<UserResponse>> toggleStatus(@PathVariable("userId") Long userId);

    @GetMapping("/roles")
    @PreAuthorize("isAuthenticated()")
    ResponseEntity<ApiResponse<List<RoleOptionResponse>>> getAvailableRoles();
    @PostMapping("/{userId}/avatar")
    @PreAuthorize("isAuthenticated()")
    ResponseEntity<ApiResponse<UserResponse>> uploadAvatar(
            @PathVariable("userId") Long userId,
            @RequestParam("file") org.springframework.web.multipart.MultipartFile file,
            @org.springframework.security.core.annotation.AuthenticationPrincipal com.vela.security.UserPrincipal principal
    );

    @DeleteMapping("/{userId}/avatar")
    @PreAuthorize("isAuthenticated()")
    ResponseEntity<ApiResponse<UserResponse>> deleteAvatar(
            @PathVariable("userId") Long userId,
            @org.springframework.security.core.annotation.AuthenticationPrincipal com.vela.security.UserPrincipal principal
    );
}
