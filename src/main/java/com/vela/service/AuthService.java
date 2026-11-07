package com.vela.service;

import com.vela.entity.Role;
import com.vela.model.request.LoginRequest;
import com.vela.model.request.OAuthLoginRequest;
import com.vela.model.request.RegisterRequest;
import com.vela.model.request.SwitchRoleRequest;
import com.vela.model.response.AuthResponse;
import com.vela.model.response.UserResponse;

import java.util.Set;

public interface AuthService {

    AuthResponse login(LoginRequest request);

    AuthResponse loginOAuth(OAuthLoginRequest request);

    AuthResponse register(RegisterRequest request);

    AuthResponse switchActiveRole(String email, SwitchRoleRequest request);

    UserResponse assignRolesToUser(Long userId, Set<Role> roles);

    UserResponse getCurrentUserProfile(String email);
}
