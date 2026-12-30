package com.vela.service.impl;

import com.vela.entity.Role;
import com.vela.entity.Salon;
import com.vela.entity.User;
import com.vela.model.request.LoginRequest;
import com.vela.model.request.OAuthLoginRequest;
import com.vela.model.request.RegisterRequest;
import com.vela.model.request.SwitchRoleRequest;
import com.vela.model.response.AuthResponse;
import com.vela.model.response.UserResponse;
import com.vela.repository.SalonRepository;
import com.vela.repository.UserRepository;
import com.vela.security.GoogleIdTokenVerifier;
import com.vela.security.JwtTokenProvider;
import com.vela.security.UserPrincipal;
import com.vela.service.AuthService;
import com.vela.service.UserDeviceService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.HashSet;
import java.util.Set;

@Service
@RequiredArgsConstructor
public class AuthServiceImpl implements AuthService {

    private final AuthenticationManager authenticationManager;
    private final UserRepository userRepository;
    private final SalonRepository salonRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtTokenProvider tokenProvider;
    private final UserDeviceService userDeviceService;
    private final GoogleIdTokenVerifier googleIdTokenVerifier;
    private final com.vela.security.AppleIdTokenVerifier appleIdTokenVerifier;
    private final com.vela.security.AppleSignInService appleSignInService;
    private final com.vela.school.EnrolmentService enrolments;
    private final com.vela.roles.PermissionResolver permissionResolver;

    /**
     * Anyone may sign up as a client. Stylists, students, managers and admins are added by their business (Team,
     * Students, or a school's registration link, which the school controls), never by choosing a role here.
     */
    private static final Set<Role> SELF_SIGNUP_ROLES = Set.of(Role.ROLE_CLIENT);

    private static void restrictToSelfSignupRoles(Set<Role> roles) {
        if (!SELF_SIGNUP_ROLES.containsAll(roles)) {
            throw new IllegalArgumentException(
                    "Sign up as a client. Stylists and students are added by their salon or school.");
        }
    }

    @Override
    @Transactional
    public AuthResponse login(LoginRequest request) {
        String cleanEmail = request.getEmail() != null ? request.getEmail().trim().toLowerCase() : "";

        // Check if user exists by email
        User existingUser = userRepository.findByEmail(cleanEmail).orElse(null);
        if (existingUser == null) {
            throw new BadCredentialsException("Invalid username and password");
        }

        // Check if user is registered with Google OAuth and has no local password
        if (existingUser.getPasswordHash() == null || existingUser.getPasswordHash().isBlank()) {
            if ("GOOGLE".equalsIgnoreCase(existingUser.getAuthProvider())) {
                throw new BadCredentialsException("This account was created with Google. Please tap 'Continue with Google' to sign in.");
            }
            if ("APPLE".equalsIgnoreCase(existingUser.getAuthProvider())) {
                throw new BadCredentialsException("This account was created with Apple. Please tap 'Sign in with Apple'.");
            }
        }

        // Check if password is valid
        if (!passwordEncoder.matches(request.getPassword(), existingUser.getPasswordHash())) {
            throw new BadCredentialsException("Invalid password");
        }

        Authentication authentication = authenticationManager.authenticate(
                new UsernamePasswordAuthenticationToken(cleanEmail, request.getPassword())
        );

        // The token lists every role the person holds, whatever role they were last using the app as.
        UserPrincipal principal = new UserPrincipal(existingUser);
        String token = tokenProvider.generateToken(principal);

        // Record device login in user_devices table
        userDeviceService.recordDeviceLogin(
                existingUser,
                request.getDeviceUniqueId(),
                request.getDeviceName(),
                request.getDeviceModel(),
                request.getDeviceType(),
                request.getOsVersion(),
                request.getAppVersion(),
                null,
                null
        );

        return AuthResponse.builder()
                .token(token)
                .tokenType("Bearer")
                .expiresInMs(tokenProvider.getExpirationMs())
                .user(UserResponse.fromEntity(existingUser))
                .build();
    }

    @Override
    @Transactional
    public AuthResponse loginOAuth(OAuthLoginRequest request) {
        // Never trust the email / id sent by the app: take them from a verified Google or Apple token.
        boolean apple = "APPLE".equalsIgnoreCase(request.getProvider());
        if (apple) {
            com.vela.security.AppleIdTokenVerifier.AppleIdentity identity = appleIdTokenVerifier.verify(request.getIdToken(), request.getNonce());
            request.setProvider("APPLE");
            request.setProviderId(identity.subject());
            request.setEmail(identity.email());
            request.setAvatarUrl(null);
            // Apple shares the name only on the first sign-in; keep what the app sent, if anything.
            String name = request.getFullName() == null ? "" : request.getFullName().trim();
            request.setFullName(name.isEmpty() ? null : (name.length() > 120 ? name.substring(0, 120) : name));
        } else if ("GOOGLE".equalsIgnoreCase(request.getProvider())) {
            GoogleIdTokenVerifier.GoogleIdentity identity = googleIdTokenVerifier.verify(request.getIdToken());
            request.setProvider("GOOGLE");
            request.setProviderId(identity.subject());
            request.setEmail(identity.email());
            if (identity.name() != null && !identity.name().isBlank()) request.setFullName(identity.name());
            if (identity.picture() != null && (request.getAvatarUrl() == null || request.getAvatarUrl().isBlank())) {
                request.setAvatarUrl(identity.picture());
            }
        } else {
            throw new BadCredentialsException("Sign in with Google or Apple, or use your email and password");
        }

        // Find existing user by provider and providerId, or by email
        java.util.Optional<User> found = userRepository.findByAuthProviderAndProviderId(request.getProvider(), request.getProviderId());
        if (found.isEmpty() && request.getEmail() != null) found = userRepository.findByEmail(request.getEmail());
        if (found.isEmpty() && request.getEmail() == null) {
            throw new BadCredentialsException("Apple didn't share an email for this sign-in. On your iPhone open Settings › "
                    + "your name › Sign-In & Security › Sign in with Apple, choose Vela Muse, tap Stop Using, then try again.");
        }
        if (found.isPresent() && !found.get().isActive()) {
            throw new BadCredentialsException("This account is turned off. Please contact your salon.");
        }
        if (request.getFullName() == null || request.getFullName().isBlank()) request.setFullName("Vela Muse client");
        User user = found
                .orElseGet(() -> {
                    // Create new user account via OAuth signup
                    Salon salon = null;
                    if (request.getSalonId() != null) {
                        salon = salonRepository.findById(request.getSalonId()).orElse(null);
                    }
                    if (salon == null) {
                        salon = salonRepository.findAll().stream().findFirst().orElse(null);
                    }

                    Set<Role> assignedRoles = new HashSet<>();
                    if (request.getRoles() != null && !request.getRoles().isEmpty()) {
                        assignedRoles.addAll(request.getRoles());
                    } else if (request.getInitialRoles() != null && !request.getInitialRoles().isEmpty()) {
                        assignedRoles.addAll(request.getInitialRoles());
                    } else if (request.getRole() != null) {
                        assignedRoles.add(request.getRole());
                    } else {
                        assignedRoles.add(Role.ROLE_CLIENT);
                    }
                    restrictToSelfSignupRoles(assignedRoles);

                    Role activeRole = assignedRoles.iterator().next();
                    String countryCode = normalizeCountryCode(request.getCountryCode());
                    String oauthPhone = validateAndNormalizePhone(request.getPhone());

                    User newUser = User.builder()
                            .email(request.getEmail().toLowerCase().trim())
                            .fullName(request.getFullName())
                            .countryCode(countryCode)
                            .phone(oauthPhone)
                            .avatarUrl(request.getAvatarUrl())
                            .authProvider(request.getProvider().toUpperCase())
                            .providerId(request.getProviderId())
                            .salon(salon)
                            .roles(assignedRoles)
                            .activeRole(activeRole)
                            .verified(true)
                            .active(true)
                            .build();
                    return userRepository.save(newUser);
                });

        // Ensure user is persisted to DB
        if (user.getUserId() == null) {
            user = userRepository.save(user);
        } else {
            // Update provider details, avatar, or phone if existing local user logs in via OAuth
            boolean updated = false;
            if (user.getProviderId() == null) {
                user.setAuthProvider(request.getProvider().toUpperCase());
                user.setProviderId(request.getProviderId());
                updated = true;
            }
            if (request.getAvatarUrl() != null && user.getAvatarUrl() == null) {
                user.setAvatarUrl(request.getAvatarUrl());
                updated = true;
            }
            if (request.getCountryCode() != null && !request.getCountryCode().isBlank()) {
                user.setCountryCode(normalizeCountryCode(request.getCountryCode()));
                updated = true;
            }
            String oauthPhone = validateAndNormalizePhone(request.getPhone());
            if (oauthPhone != null && user.getPhone() == null) {
                user.setPhone(oauthPhone);
                updated = true;
            }
            if (updated) {
                user = userRepository.save(user);
            }
        }

        // Apple: keep a refresh token so the sign-in can be revoked if the account is deleted.
        if (apple && request.getAuthorizationCode() != null) {
            String refresh = appleSignInService.exchangeCode(request.getAuthorizationCode());
            if (refresh != null) {
                user.setAppleRefreshToken(refresh);
                user = userRepository.save(user);
            }
        }

        UserPrincipal principal = new UserPrincipal(user);
        String token = tokenProvider.generateToken(principal);

        // Record device login in user_devices table
        userDeviceService.recordDeviceLogin(
                user,
                request.getDeviceUniqueId(),
                request.getDeviceName(),
                request.getDeviceModel(),
                request.getDeviceType(),
                request.getOsVersion(),
                request.getAppVersion(),
                null,
                null
        );

        return AuthResponse.builder()
                .token(token)
                .tokenType("Bearer")
                .expiresInMs(tokenProvider.getExpirationMs())
                .user(UserResponse.fromEntity(user))
                .build();
    }

    @Override
    @Transactional
    public AuthResponse register(RegisterRequest request) {
        String cleanEmail = request.getEmail() != null ? request.getEmail().trim().toLowerCase() : "";

        // Check if user already exists with this email
        if (userRepository.existsByEmail(cleanEmail)) {
            throw new IllegalArgumentException("User already exists with this email");
        }

        String countryCode = normalizeCountryCode(request.getCountryCode());
        String normalizedPhone = null;
        if (request.getPhone() != null && !request.getPhone().trim().isEmpty()) {
            normalizedPhone = validateAndNormalizePhone(request.getPhone());
            String e164 = countryCode + normalizedPhone;
            if (userRepository.existsByPhoneVariations(e164, normalizedPhone, request.getPhone().trim())) {
                throw new IllegalArgumentException("User already exists with this phone number");
            }
        }

        Salon salon = null;
        if (request.getSalonId() != null) {
            salon = salonRepository.findById(request.getSalonId()).orElse(null);
        }
        if (salon == null) {
            salon = salonRepository.findAll().stream().findFirst().orElse(null);
        }

        // Set roles: support multiple roles, single role, or default to CLIENT
        Set<Role> assignedRoles = new HashSet<>();
        if (request.getRoles() != null && !request.getRoles().isEmpty()) {
            assignedRoles.addAll(request.getRoles());
        } else if (request.getRole() != null) {
            assignedRoles.add(request.getRole());
        } else {
            assignedRoles.add(Role.ROLE_CLIENT);
        }
        restrictToSelfSignupRoles(assignedRoles);

        Role activeRole = assignedRoles.iterator().next();

        User user = User.builder()
                .fullName(request.getFullName())
                .email(cleanEmail)
                .countryCode(countryCode)
                .phone(normalizedPhone)
                .passwordHash(passwordEncoder.encode(request.getPassword()))
                .authProvider("LOCAL")
                .roles(assignedRoles)
                .activeRole(activeRole)
                .salon(salon)
                .verified(true)
                .active(true)
                .build();

        user = userRepository.save(user);

        UserPrincipal principal = new UserPrincipal(user);
        String token = tokenProvider.generateToken(principal);

        // Record device login in user_devices table
        userDeviceService.recordDeviceLogin(
                user,
                request.getDeviceUniqueId(),
                request.getDeviceName(),
                request.getDeviceModel(),
                request.getDeviceType(),
                request.getOsVersion(),
                request.getAppVersion(),
                null,
                null
        );

        return AuthResponse.builder()
                .token(token)
                .tokenType("Bearer")
                .expiresInMs(tokenProvider.getExpirationMs())
                .user(UserResponse.fromEntity(user))
                .build();
    }

    @Override
    @Transactional
    public AuthResponse switchActiveRole(String email, SwitchRoleRequest request) {
        User user = userRepository.findByEmail(email)
                .orElseThrow(() -> new UsernameNotFoundException("User not found with email: " + email));

        if (!user.hasRole(request.getTargetRole())) {
            throw new IllegalArgumentException("User does not hold the requested role: " + request.getTargetRole());
        }
        if (request.getTargetRole() == Role.ROLE_STUDENT && enrolments.statusOf(user).past()) {
            throw new IllegalArgumentException("You're no longer a current student at your school");
        }

        // An admin may look at the app as one of their business's named roles (for example "Instructor").
        Long customRoleId = request.getCustomRoleId();
        if (customRoleId != null && permissionResolver.viewableCustomRoles(user).stream()
                .noneMatch(r -> r.getId().equals(customRoleId) && r.getBaseRole() == request.getTargetRole())) {
            throw new IllegalArgumentException("That role can't be used here");
        }

        user.setActiveRole(request.getTargetRole());
        user.setActiveCustomRoleId(customRoleId);
        user = userRepository.save(user);

        UserPrincipal principal = new UserPrincipal(user);
        String token = tokenProvider.generateToken(principal);

        return AuthResponse.builder()
                .token(token)
                .tokenType("Bearer")
                .expiresInMs(tokenProvider.getExpirationMs())
                .user(UserResponse.fromEntity(user))
                .build();
    }

    @Override
    @Transactional
    public UserResponse assignRolesToUser(Long userId, Set<Role> roles) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new IllegalArgumentException("User not found with ID: " + userId));

        if (roles != null && !roles.isEmpty()) {
            user.getRoles().addAll(roles);
            if (user.getActiveRole() == null) {
                user.setActiveRole(roles.iterator().next());
            }
            user = userRepository.save(user);
        }

        return UserResponse.fromEntity(user);
    }

    @Override
    @Transactional(readOnly = true)
    public UserResponse getCurrentUserProfile(String email) {
        User user = userRepository.findByEmail(email)
                .orElseThrow(() -> new UsernameNotFoundException("User not found with email: " + email));
        return UserResponse.fromEntity(user);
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
}
