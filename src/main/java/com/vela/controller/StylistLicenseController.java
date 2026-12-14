package com.vela.controller;

import com.vela.entity.AuditCategory;
import com.vela.entity.AuditOperationType;
import com.vela.entity.Role;
import com.vela.entity.User;
import com.vela.model.request.LicenseRequest;
import com.vela.model.response.ApiResponse;
import com.vela.model.response.UserResponse;
import com.vela.repository.UserRepository;
import com.vela.security.AccessRules;
import com.vela.security.UserPrincipal;
import com.vela.service.AuditLogService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;

/**
 * State cosmetology licenses. Stylists enter their own license (it becomes PENDING);
 * a manager of their salon or an admin checks it with the state board and marks it VERIFIED.
 * Only verified, unexpired stylists may sign consultations or supervise students.
 */
@RestController
@RequestMapping("/api/v1/users")
@RequiredArgsConstructor
public class StylistLicenseController {

    /** 50 states + DC + Puerto Rico. */
    private static final Set<String> US_STATES = Set.of(
            "AL", "AK", "AZ", "AR", "CA", "CO", "CT", "DE", "FL", "GA", "HI", "ID", "IL", "IN", "IA", "KS",
            "KY", "LA", "ME", "MD", "MA", "MI", "MN", "MS", "MO", "MT", "NE", "NV", "NH", "NJ", "NM", "NY",
            "NC", "ND", "OH", "OK", "OR", "PA", "RI", "SC", "SD", "TN", "TX", "UT", "VT", "VA", "WA", "WV",
            "WI", "WY", "DC", "PR");

    private final UserRepository users;
    private final AccessRules accessRules;
    private final AuditLogService audit;

    /** Stylist submits or updates their own license. Any change needs re-verification. */
    @PutMapping("/me/license")
    @PreAuthorize("hasAuthority('ROLE_STYLIST')")
    @Transactional
    public ResponseEntity<ApiResponse<UserResponse>> submitOwnLicense(@Valid @RequestBody LicenseRequest req) {
        UserPrincipal me = accessRules.current();
        User user = users.findById(me.getUserId()).orElseThrow();
        String state = req.getLicenseState().toUpperCase(Locale.ROOT);
        if (!US_STATES.contains(state)) throw new IllegalArgumentException("Unknown US state: " + state);
        if (req.getLicenseExpiry().isBefore(LocalDate.now())) {
            throw new IllegalArgumentException("This license has already expired");
        }
        String number = req.getLicenseNumber().trim().toUpperCase(Locale.ROOT);
        boolean changed = !Objects.equals(number, user.getLicenseNumber())
                || !Objects.equals(state, user.getLicenseState())
                || !Objects.equals(req.getLicenseExpiry(), user.getLicenseExpiry());
        user.setLicenseNumber(number);
        user.setLicenseState(state);
        user.setLicenseExpiry(req.getLicenseExpiry());
        if (changed) {
            user.setLicenseVerifiedAt(null);
            user.setLicenseVerifiedBy(null);
        }
        User saved = users.save(user);
        log(saved, me, "LICENSE_SUBMITTED", "Submitted license " + state + " " + number + " (pending verification)");
        return ResponseEntity.ok(ApiResponse.ok(UserResponse.fromEntity(saved),
                changed ? "License saved. Your manager will verify it." : "License unchanged"));
    }

    /** Manager (own salon) or admin confirms the license with the state board. */
    @PostMapping("/{userId}/license/verify")
    @PreAuthorize("hasAuthority('ROLE_ADMIN') or hasAuthority('PERM_TEAM_MANAGE')")
    @Transactional
    public ResponseEntity<ApiResponse<UserResponse>> verify(@PathVariable("userId") Long userId) {
        UserPrincipal me = accessRules.current();
        accessRules.requireNotSelf(userId, "verify the license of");
        User user = accessRules.requireCanManage(userId);
        if (!user.hasRole(Role.ROLE_STYLIST)) throw new IllegalArgumentException("Only stylists hold a license here");
        String status = user.getLicenseStatus();
        if ("NONE".equals(status)) throw new IllegalArgumentException("This stylist has not entered a license yet");
        if ("EXPIRED".equals(status)) throw new IllegalArgumentException("This license has expired; ask for a renewed one");
        user.setLicenseVerifiedAt(LocalDateTime.now());
        user.setLicenseVerifiedBy(me.getUserId());
        User saved = users.save(user);
        log(saved, me, "LICENSE_VERIFIED", "Verified license " + saved.getLicenseState() + " " + saved.getLicenseNumber()
                + " (expires " + saved.getLicenseExpiry() + ")");
        return ResponseEntity.ok(ApiResponse.ok(UserResponse.fromEntity(saved), "License verified"));
    }

    /** Withdraw a verification (e.g. license suspended). The stylist can no longer sign. */
    @DeleteMapping("/{userId}/license/verify")
    @PreAuthorize("hasAuthority('ROLE_ADMIN') or hasAuthority('PERM_TEAM_MANAGE')")
    @Transactional
    public ResponseEntity<ApiResponse<UserResponse>> unverify(@PathVariable("userId") Long userId) {
        UserPrincipal me = accessRules.current();
        User user = accessRules.requireCanManage(userId);
        user.setLicenseVerifiedAt(null);
        user.setLicenseVerifiedBy(null);
        User saved = users.save(user);
        log(saved, me, "LICENSE_UNVERIFIED", "License verification withdrawn");
        return ResponseEntity.ok(ApiResponse.ok(UserResponse.fromEntity(saved), "License verification withdrawn"));
    }

    /** Turn "consultations need approval" on or off for a stylist (e.g. a newly licensed one). */
    @PutMapping("/{userId}/needs-approval")
    @PreAuthorize("hasAuthority('ROLE_ADMIN') or hasAuthority('PERM_TEAM_MANAGE')")
    @Transactional
    public ResponseEntity<ApiResponse<UserResponse>> setNeedsApproval(@PathVariable("userId") Long userId,
                                                                      @RequestBody java.util.Map<String, Object> body) {
        UserPrincipal me = accessRules.current();
        accessRules.requireNotSelf(userId, "change the approval setting of");
        User user = accessRules.requireCanManage(userId);
        if (!user.hasRole(Role.ROLE_STYLIST)) throw new IllegalArgumentException("Only stylists have this setting; students always need approval");
        boolean on = Boolean.TRUE.equals(body.get("needsApproval"));
        user.setNeedsApproval(on);
        User saved = users.save(user);
        log(saved, me, on ? "APPROVAL_REQUIRED" : "APPROVAL_NOT_REQUIRED",
                on ? "Consultations need approval before signing" : "Consultations no longer need approval");
        return ResponseEntity.ok(ApiResponse.ok(UserResponse.fromEntity(saved),
                on ? saved.getFullName() + "'s consultations now need approval" : saved.getFullName() + " can sign on their own again"));
    }

    private void log(User target, UserPrincipal actor, String action, String description) {
        try {
            audit.log(AuditOperationType.UPDATE, AuditCategory.USER_MANAGEMENT, action, description,
                    actor.getUserId(), actor.getUsername(), actor.getFullName(),
                    actor.getActiveRole() != null ? actor.getActiveRole().name() : null,
                    "User", String.valueOf(target.getUserId()), target.getFullName(), null, null, true);
        } catch (Exception ignored) {
            // auditing must never block the license change
        }
    }

    /** For other services: may this user act as the licensed professional? */
    public static boolean isLicensedProfessional(User user) {
        return user != null && user.hasRole(Role.ROLE_STYLIST) && user.isLicenseValid();
    }

    /** Thrown text reused by signing and supervision. */
    public static AccessDeniedException notLicensed() {
        return new AccessDeniedException(
                "Your stylist license must be entered in your profile and verified by your manager first");
    }
}
