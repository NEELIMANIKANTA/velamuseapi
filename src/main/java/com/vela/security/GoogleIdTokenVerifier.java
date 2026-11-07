package com.vela.security;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.stereotype.Component;

import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Verifies a Google Sign-In ID token: signature (Google's public keys), expiry,
 * issuer and audience (our OAuth client IDs). Only after this do we trust the
 * email and Google user id it contains.
 */
@Slf4j
@Component
public class GoogleIdTokenVerifier {

    private static final Set<String> ISSUERS = Set.of("accounts.google.com", "https://accounts.google.com");

    private final NimbusJwtDecoder decoder;

    public GoogleIdTokenVerifier(@Value("${google.oauth.client-ids}") String clientIds) {
        Set<String> audiences = Arrays.stream(clientIds.split(","))
                .map(String::trim).filter(s -> !s.isEmpty()).collect(Collectors.toSet());
        if (audiences.isEmpty()) {
            throw new IllegalStateException("google.oauth.client-ids must list at least one Google OAuth client ID");
        }

        OAuth2TokenValidator<Jwt> issuer = jwt -> ISSUERS.contains(String.valueOf(jwt.getClaimAsString("iss")))
                ? OAuth2TokenValidatorResult.success()
                : OAuth2TokenValidatorResult.failure(new OAuth2Error("invalid_token", "Wrong issuer", null));
        OAuth2TokenValidator<Jwt> audience = jwt -> {
            List<String> aud = jwt.getAudience();
            return aud != null && aud.stream().anyMatch(audiences::contains)
                    ? OAuth2TokenValidatorResult.success()
                    : OAuth2TokenValidatorResult.failure(new OAuth2Error("invalid_token",
                        "Token is for client " + aud + " but this server accepts " + audiences
                                + " (update google.oauth.client-ids and restart)", null));
        };
        // Shown at startup so a restart visibly confirms which client IDs are accepted.
        log.info("Google sign-in accepts client IDs: {}", audiences);

        this.decoder = NimbusJwtDecoder.withJwkSetUri("https://www.googleapis.com/oauth2/v3/certs").build();
        this.decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(
                JwtValidators.createDefault(), issuer, audience));
    }

    /** Verified identity from a Google ID token. */
    public record GoogleIdentity(String subject, String email, String name, String picture) {}

    public GoogleIdentity verify(String idToken) {
        if (idToken == null || idToken.isBlank()) {
            throw new BadCredentialsException("Google sign-in token is missing. Please update the app and try again.");
        }
        Jwt jwt;
        try {
            jwt = decoder.decode(idToken.trim());
        } catch (JwtException e) {
            // The reason (wrong client, expired, key server unreachable...) goes to the server log only;
            // the token itself is never logged.
            log.warn("Google ID token rejected: {}", e.getMessage());
            throw new BadCredentialsException("Google sign-in could not be verified. Please try again.");
        }
        Object verified = jwt.getClaims().get("email_verified");
        boolean emailVerified = Boolean.TRUE.equals(verified) || "true".equalsIgnoreCase(String.valueOf(verified));
        String email = jwt.getClaimAsString("email");
        if (email == null || email.isBlank() || !emailVerified) {
            throw new BadCredentialsException("Your Google account email is not verified.");
        }
        return new GoogleIdentity(jwt.getSubject(), email.trim().toLowerCase(),
                jwt.getClaimAsString("name"), jwt.getClaimAsString("picture"));
    }
}
