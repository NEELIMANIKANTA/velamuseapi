package com.vela.security;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import java.util.stream.Collectors;

/**
 * Verifies a Sign in with Apple identity token: Apple's signature, issuer, audience (our bundle ID
 * or web Services ID), expiry and the one-time nonce the app generated. Only then do we trust the
 * Apple user id and email it carries.
 */
@Slf4j
@Component
public class AppleIdTokenVerifier {

    static final String ISSUER = "https://appleid.apple.com";

    private final NimbusJwtDecoder decoder;
    private final Set<String> audiences;

    public AppleIdTokenVerifier(@Value("${vela.apple.client-ids:com.velamuse.app}") String clientIds,
                                @Value("${vela.apple.base-url:https://appleid.apple.com}") String baseUrl) {
        this.audiences = Arrays.stream(clientIds.split(",")).map(String::trim).filter(s -> !s.isEmpty())
                .collect(Collectors.toSet());
        OAuth2TokenValidator<Jwt> issuer = jwt -> ISSUER.equals(jwt.getClaimAsString("iss"))
                ? OAuth2TokenValidatorResult.success()
                : OAuth2TokenValidatorResult.failure(new OAuth2Error("invalid_token", "Wrong issuer", null));
        OAuth2TokenValidator<Jwt> audience = jwt -> {
            List<String> aud = jwt.getAudience();
            return aud != null && aud.stream().anyMatch(audiences::contains)
                    ? OAuth2TokenValidatorResult.success()
                    : OAuth2TokenValidatorResult.failure(new OAuth2Error("invalid_token",
                        "Token is for " + aud + " but this server accepts " + audiences, null));
        };
        this.decoder = NimbusJwtDecoder.withJwkSetUri(baseUrl.replaceAll("/$", "") + "/auth/keys").build();
        this.decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(JwtValidators.createDefault(), issuer, audience));
        log.info("Sign in with Apple accepts client IDs: {}", audiences);
    }

    /** Verified identity. {@code email} may be an Apple private-relay address; it can be null on later sign-ins. */
    public record AppleIdentity(String subject, String email) {}

    /**
     * @param rawNonce the random string the app generated; Apple's token carries its SHA-256 (hex).
     */
    public AppleIdentity verify(String identityToken, String rawNonce) {
        if (identityToken == null || identityToken.isBlank()) {
            throw new BadCredentialsException("Apple sign-in token is missing. Please update the app and try again.");
        }
        if (rawNonce == null || rawNonce.isBlank()) {
            throw new BadCredentialsException("Apple sign-in could not be verified. Please try again.");
        }
        Jwt jwt;
        try {
            jwt = decoder.decode(identityToken.trim());
        } catch (JwtException e) {
            log.warn("Apple identity token rejected: {}", e.getMessage());
            throw new BadCredentialsException("Apple sign-in could not be verified. Please try again.");
        }
        String expected = sha256Hex(rawNonce.trim());
        if (!MessageDigest.isEqual(expected.getBytes(StandardCharsets.US_ASCII),
                String.valueOf(jwt.getClaimAsString("nonce")).getBytes(StandardCharsets.US_ASCII))) {
            log.warn("Apple identity token rejected: nonce mismatch");
            throw new BadCredentialsException("Apple sign-in could not be verified. Please try again.");
        }
        String email = jwt.getClaimAsString("email");
        Object verified = jwt.getClaims().get("email_verified");
        boolean emailVerified = Boolean.TRUE.equals(verified) || "true".equalsIgnoreCase(String.valueOf(verified));
        if (email != null && !emailVerified) email = null;
        return new AppleIdentity(jwt.getSubject(), email == null ? null : email.trim().toLowerCase(Locale.ROOT));
    }

    static String sha256Hex(String s) {
        try {
            byte[] d = MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (byte b : d) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
