package com.vela.service;

import com.vela.model.request.UserCreateRequest;
import com.vela.model.request.UserUpdateRequest;
import com.vela.model.response.RoleOptionResponse;
import com.vela.model.response.UserPageResponse;
import com.vela.model.response.UserResponse;

import java.util.List;

public interface UserService {

    UserPageResponse getUsers(int page, int size, String search, String role);

    /** Same as {@link #getUsers} but limited to one salon when {@code salonScope} is not null. */
    UserPageResponse getUsers(int page, int size, String search, String role, Long salonScope);

    UserResponse getUserById(Long userId);

    UserResponse createUser(UserCreateRequest request);

    UserResponse updateUser(Long userId, UserUpdateRequest request);

    void deleteUser(Long userId);

    UserResponse toggleUserStatus(Long userId);

    List<RoleOptionResponse> getAvailableRoles();
    UserResponse uploadAvatar(Long userId, org.springframework.web.multipart.MultipartFile file, com.vela.security.UserPrincipal principal);

    UserResponse removeAvatar(Long userId, com.vela.security.UserPrincipal principal);
}
