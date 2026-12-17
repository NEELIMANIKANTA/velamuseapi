package com.vela.service.impl;

import com.vela.entity.Role;
import com.vela.entity.Salon;
import com.vela.entity.User;
import com.vela.model.request.UserCreateRequest;
import com.vela.model.request.UserUpdateRequest;
import com.vela.model.response.RoleOptionResponse;
import com.vela.model.response.UserPageResponse;
import com.vela.model.response.UserResponse;
import com.vela.repository.SalonRepository;
import com.vela.repository.UserRepository;
import com.vela.service.UserService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class UserServiceImpl implements UserService {

    private final UserRepository userRepository;
    private final SalonRepository salonRepository;
    private final PasswordEncoder passwordEncoder;
    private final com.vela.service.StorageService storageService;
    private final org.springframework.jdbc.core.JdbcTemplate jdbcTemplate;
    private final com.vela.school.EnrolmentService enrolments;
    private final com.vela.school.MentorAssignService mentorAssign;

    @jakarta.annotation.PostConstruct
    public void ensureAvatarColumnIsLongText() {
        try {
            jdbcTemplate.execute("ALTER TABLE users MODIFY COLUMN avatar_url LONGTEXT");
            log.info("Verified users.avatar_url is LONGTEXT in MySQL");
        } catch (Exception e) {
            log.warn("Could not alter avatar_url to LONGTEXT (may already be set): {}", e.getMessage());
        }
    }

    @Override
    @Transactional(readOnly = true)
    public UserPageResponse getUsers(int page, int size, String search, String roleStr) {
        return getUsers(page, size, search, roleStr, null);
    }

    @Override
    @Transactional(readOnly = true)
    public UserPageResponse getUsers(int page, int size, String search, String roleStr, Long salonScope) {
        if (page < 0) page = 0;
        if (size <= 0) size = 10;
        if (size > 100) size = 100;

        Pageable pageable = PageRequest.of(page, size, Sort.by(Sort.Direction.DESC, "userId"));

        Role targetRole = null;
        if (roleStr != null && !roleStr.isBlank() && !"ALL".equalsIgnoreCase(roleStr)) {
            try {
                String normalizedRole = roleStr.toUpperCase().trim();
                if (!normalizedRole.startsWith("ROLE_")) {
                    normalizedRole = "ROLE_" + normalizedRole;
                }
                targetRole = Role.valueOf(normalizedRole);
            } catch (IllegalArgumentException e) {
                log.warn("Invalid role query filter: {}", roleStr);
            }
        }

        String cleanSearch = (search != null && !search.isBlank()) ? search.trim() : null;

        Page<User> userPage;
        if (salonScope != null) {
            userPage = userRepository.findInSalon(salonScope, targetRole, cleanSearch, pageable);
        } else if (targetRole != null && cleanSearch != null) {
            userPage = userRepository.findByRoleAndSearch(targetRole, cleanSearch, pageable);
        } else if (targetRole != null) {
            userPage = userRepository.findByRole(targetRole, pageable);
        } else if (cleanSearch != null) {
            userPage = userRepository.findBySearch(cleanSearch, pageable);
        } else {
            userPage = userRepository.findAll(pageable);
        }

        List<UserResponse> userResponses = userPage.getContent().stream()
                .map(UserResponse::fromEntity)
                .collect(Collectors.toList());

        return UserPageResponse.builder()
                .users(userResponses)
                .pageNumber(userPage.getNumber())
                .pageSize(userPage.getSize())
                .totalElements(userPage.getTotalElements())
                .totalPages(userPage.getTotalPages())
                .first(userPage.isFirst())
                .last(userPage.isLast())
                .hasNext(userPage.hasNext())
                .hasPrevious(userPage.hasPrevious())
                .build();
    }

    @Override
    @Transactional(readOnly = true)
    public UserResponse getUserById(Long userId) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new IllegalArgumentException("User not found with ID: " + userId));
        return UserResponse.fromEntity(user);
    }

    @Override
    @Transactional
    public UserResponse createUser(UserCreateRequest request) {
        String cleanEmail = request.getEmail().trim().toLowerCase();

        if (userRepository.existsByEmail(cleanEmail)) {
            throw new IllegalArgumentException("A user with this email address already exists");
        }

        String countryCode = normalizeCountryCode(request.getCountryCode());
        String normalizedPhone = null;
        if (request.getPhone() != null && !request.getPhone().isBlank()) {
            normalizedPhone = validateAndNormalizePhone(request.getPhone());
        }

        Set<Role> assignedRoles = new HashSet<>();
        if (request.getRoles() != null && !request.getRoles().isEmpty()) {
            assignedRoles.addAll(request.getRoles());
        }
        if (request.getRole() != null) {
            assignedRoles.add(request.getRole());
        }
        if (assignedRoles.isEmpty()) {
            assignedRoles.add(Role.ROLE_CLIENT);
        }

        Salon salon = null;
        if (request.getSalonId() != null) {
            salon = salonRepository.findById(request.getSalonId()).orElse(null);
        }

        Role primaryRole = assignedRoles.iterator().next();

        User newUser = User.builder()
                .fullName(request.getFullName().trim())
                .email(cleanEmail)
                .countryCode(countryCode)
                .phone(normalizedPhone)
                .passwordHash(passwordEncoder.encode(request.getPassword()))
                .roles(assignedRoles)
                .activeRole(primaryRole)
                .salon(salon)
                .authProvider("LOCAL")
                .active(true)
                .verified(true)
                .createdAt(LocalDateTime.now())
                .build();

        User saved = userRepository.save(newUser);
        log.info("Created new user ID: {} with roles: {}", saved.getUserId(), saved.getRoles());
        return UserResponse.fromEntity(saved);
    }

    @Override
    @Transactional
    public UserResponse updateUser(Long userId, UserUpdateRequest request) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new IllegalArgumentException("User not found with ID: " + userId));
        Set<Long> taughtBefore = mentorAssign.teachingAt(user);

        if (request.getFullName() != null && !request.getFullName().isBlank()) {
            user.setFullName(request.getFullName().trim());
        }

        if (request.getEmail() != null && !request.getEmail().isBlank()) {
            String cleanEmail = request.getEmail().trim().toLowerCase();
            if (!cleanEmail.equalsIgnoreCase(user.getEmail())) {
                if (userRepository.existsByEmail(cleanEmail)) {
                    throw new IllegalArgumentException("Email " + cleanEmail + " is already taken by another user");
                }
                user.setEmail(cleanEmail);
            }
        }

        if (request.getCountryCode() != null && !request.getCountryCode().isBlank()) {
            user.setCountryCode(normalizeCountryCode(request.getCountryCode()));
        }

        if (request.getPhone() != null) {
            if (request.getPhone().isBlank()) {
                user.setPhone(null);
            } else {
                user.setPhone(validateAndNormalizePhone(request.getPhone()));
            }
        }

        if (request.getPassword() != null && !request.getPassword().isBlank()) {
            if (request.getPassword().length() < 6) {
                throw new IllegalArgumentException("Password must be at least 6 characters");
            }
            user.setPasswordHash(passwordEncoder.encode(request.getPassword()));
        }

        if (request.getRoles() != null && !request.getRoles().isEmpty()) {
            user.setRoles(new HashSet<>(request.getRoles()));
            if (!user.getRoles().contains(user.getActiveRole())) {
                user.setActiveRole(user.getRoles().iterator().next());
            }
        }

        if (request.getActiveRole() != null && user.hasRole(request.getActiveRole())) {
            user.setActiveRole(request.getActiveRole());
        }

        if (request.getActive() != null) {
            user.setActive(request.getActive());
        }

        if (request.getVerified() != null) {
            user.setVerified(request.getVerified());
        }

        if (request.getSalonId() != null) {
            if (request.getSalonId() <= 0) {
                user.setSalon(null);
            } else {
                Salon salon = salonRepository.findById(request.getSalonId()).orElse(null);
                user.setSalon(salon);
            }
        }

        if (request.getAvatarUrl() != null) {
            user.setAvatarUrl(request.getAvatarUrl().trim().isEmpty() ? null : request.getAvatarUrl().trim());
        }

        User updated = userRepository.save(user);
        mentorAssign.afterChange(updated, taughtBefore);
        log.info("Updated user ID: {} with roles: {}", updated.getUserId(), updated.getRoles());
        return UserResponse.fromEntity(updated);
    }

    @Override
    @Transactional
    public void deleteUser(Long userId) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new IllegalArgumentException("User not found with ID: " + userId));
        // Soft delete for safety
        Set<Long> taughtBefore = mentorAssign.teachingAt(user);
        user.setActive(false);
        userRepository.save(user);
        mentorAssign.afterChange(user, taughtBefore);
        enrolments.onAccountSwitched(user);
        log.info("Soft-deleted (deactivated) user ID: {}", userId);
    }

    @Override
    @Transactional
    public UserResponse toggleUserStatus(Long userId) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new IllegalArgumentException("User not found with ID: " + userId));
        Set<Long> taughtBefore = mentorAssign.teachingAt(user);
        user.setActive(!user.isActive());
        User saved = userRepository.save(user);
        mentorAssign.afterChange(saved, taughtBefore);
        // A student's account going off or on also moves them to Withdrawn or back to Active.
        enrolments.onAccountSwitched(saved);
        log.info("Toggled active status for user ID: {} to {}", userId, saved.isActive());
        return UserResponse.fromEntity(saved);
    }

    @Override
    public List<RoleOptionResponse> getAvailableRoles() {
        return List.of(
                RoleOptionResponse.builder()
                        .role("ROLE_CLIENT")
                        .name("Client")
                        .description("Atelier client for appointments, consultation intake, and custom color portfolio.")
                        .build(),
                RoleOptionResponse.builder()
                        .role("ROLE_STYLIST")
                        .name("Stylist")
                        .description("Master colorist with access to diagnostic chair, formula lab, and client queue.")
                        .build(),
                RoleOptionResponse.builder()
                        .role("ROLE_STUDENT")
                        .name("Academy Student")
                        .description("Student apprentice tracking theory curriculum, supervised trials, and rubrics.")
                        .build(),
                RoleOptionResponse.builder()
                        .role("ROLE_MANAGER")
                        .name("Salon Manager")
                        .description("Operations leader managing chair roster, inventory replenishment, and analytics.")
                        .build(),
                RoleOptionResponse.builder()
                        .role("ROLE_ADMIN")
                        .name("System Administrator")
                        .description("Master governance across user rosters, studio configurations, and global access.")
                        .build()
        );
    }

    private String normalizeCountryCode(String code) {
        if (code == null || code.trim().isEmpty()) {
            return "+1";
        }
        String trimmed = code.trim();
        if (!trimmed.startsWith("+")) {
            trimmed = "+" + trimmed.replaceAll("[^0-9]", "");
        } else {
            trimmed = "+" + trimmed.substring(1).replaceAll("[^0-9]", "");
        }
        return trimmed.length() > 1 ? trimmed : "+1";
    }

    private String validateAndNormalizePhone(String rawPhone) {
        if (rawPhone == null || rawPhone.trim().isEmpty()) {
            return null;
        }

        String trimmed = rawPhone.trim();
        String digits = trimmed.replaceAll("[^0-9]", "");

        if (digits.isEmpty()) {
            return null;
        }

        if (digits.length() < 6 || digits.length() > 15) {
            throw new IllegalArgumentException("Phone number must contain between 6 and 15 digits");
        }

        return digits;
    }
    @Override
    @Transactional
    public UserResponse uploadAvatar(Long userId, org.springframework.web.multipart.MultipartFile file, com.vela.security.UserPrincipal principal) {
        User targetUser = userRepository.findById(userId)
                .orElseThrow(() -> new IllegalArgumentException("User not found with ID: " + userId));

        if (file == null || file.isEmpty()) {
            throw new IllegalArgumentException("Uploaded avatar file cannot be empty");
        }

        if (file.getSize() > 5L * 1024 * 1024) {
            throw new IllegalArgumentException("Avatar file size must not exceed 5 MB");
        }

        try {
            byte[] bytes = file.getBytes();
            String contentType = file.getContentType();
            if (contentType == null || !contentType.startsWith("image/")) {
                contentType = "image/jpeg";
            }

            String base64Data = java.util.Base64.getEncoder().encodeToString(bytes);
            String base64DataUrl = "data:" + contentType + ";base64," + base64Data;

            targetUser.setAvatarUrl(base64DataUrl);
            User savedUser = userRepository.save(targetUser);
            log.info("Saved avatar as Base64 in database for user ID: {} ({} KB)", userId, bytes.length / 1024);
            return UserResponse.fromEntity(savedUser);
        } catch (java.io.IOException e) {
            log.error("Failed to read image bytes for user ID {}: {}", userId, e.getMessage(), e);
            throw new RuntimeException("Failed to process uploaded avatar image: " + e.getMessage());
        }
    }

    @Override
    @Transactional
    public UserResponse removeAvatar(Long userId, com.vela.security.UserPrincipal principal) {
        User targetUser = userRepository.findById(userId)
                .orElseThrow(() -> new IllegalArgumentException("User not found with ID: " + userId));

        targetUser.setAvatarUrl(null);
        User savedUser = userRepository.save(targetUser);
        log.info("Removed avatar for user ID: {}", userId);
        return UserResponse.fromEntity(savedUser);
    }
}
