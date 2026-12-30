package com.vela.entity;

import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDateTime;
import java.util.HashSet;
import java.util.Set;

@Entity
@Table(name = "users", indexes = {
    @Index(name = "idx_user_email", columnList = "email"),
    @Index(name = "idx_user_provider", columnList = "auth_provider, provider_id")
})
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class User {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "user_id")
    private Long userId;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "salon_id")
    private Salon salon;

    @Column(nullable = false, unique = true, length = 120)
    private String email;

    @Column(name = "country_code", length = 10)
    @Builder.Default
    private String countryCode = "+1";

    @Column(length = 30)
    private String phone;

    @Column(name = "password_hash", length = 255)
    private String passwordHash; // Nullable for pure OAuth users

    @Column(name = "full_name", nullable = false, length = 120)
    private String fullName;

    // A user can hold one, multiple, or ALL roles
    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "user_roles", joinColumns = @JoinColumn(name = "user_id"))
    @Enumerated(EnumType.STRING)
    @Column(name = "role", length = 30)
    @Builder.Default
    private Set<Role> roles = new HashSet<>();

    // Active persona during session (e.g. User switching between Stylist and Client mode)
    @Enumerated(EnumType.STRING)
    @Column(name = "active_role", length = 30)
    private Role activeRole;

    /**
     * For an admin looking at the app as a named role (for example "Instructor"): that role's id. It counts only
     * while it matches the active built-in role; empty means the plain built-in role.
     */
    @Column(name = "active_custom_role_id")
    private Long activeCustomRoleId;

    @Column(name = "auth_provider", length = 30)
    @Builder.Default
    private String authProvider = "LOCAL"; // LOCAL, GOOGLE, APPLE

    @Column(name = "provider_id", length = 100)
    private String providerId;

    @Lob
    @Column(name = "avatar_url", columnDefinition = "LONGTEXT")
    private String avatarUrl;

    @Column(name = "is_verified")
    @Builder.Default
    private Boolean verified = false;

    @Column(name = "is_active")
    @Builder.Default
    private Boolean active = true;

    public boolean isActive() {
        return Boolean.TRUE.equals(this.active);
    }

    public boolean isVerified() {
        return Boolean.TRUE.equals(this.verified);
    }

    @Column(name = "created_at", updatable = false)
    private LocalDateTime createdAt;

    // ---- State cosmetology license (stylists). Verified by a manager or admin. ----

    @Column(name = "license_number", length = 40)
    private String licenseNumber;

    /** Two-letter US state code of the issuing board, e.g. NY. */
    @Column(name = "license_state", length = 2)
    private String licenseState;

    @Column(name = "license_expiry")
    private java.time.LocalDate licenseExpiry;

    /** Set when a manager/admin checked the license; cleared whenever the license changes. */
    @Column(name = "license_verified_at")
    private LocalDateTime licenseVerifiedAt;

    @Column(name = "license_verified_by")
    private Long licenseVerifiedBy;

    /**
     * A stylist whose consultations must be approved before they are signed, like a student's
     * (e.g. a newly licensed stylist). Set by the manager; null/false = signs directly.
     */
    @Column(name = "needs_approval")
    private Boolean needsApproval;

    public boolean isApprovalRequired() {
        return Boolean.TRUE.equals(needsApproval);
    }

    /** NONE, PENDING, VERIFIED or EXPIRED. */
    public String getLicenseStatus() {
        if (licenseNumber == null || licenseNumber.isBlank()) return "NONE";
        if (licenseExpiry != null && licenseExpiry.isBefore(java.time.LocalDate.now())) return "EXPIRED";
        return licenseVerifiedAt != null ? "VERIFIED" : "PENDING";
    }

    /** Verified and not expired: may sign and supervise as a licensed professional. */
    public boolean isLicenseValid() {
        return "VERIFIED".equals(getLicenseStatus());
    }

    // ---- Text messages (TCPA): separate, recorded consent for reminders and for offers. ----
    /** Appointment reminders and waitlist openings by text. */
    @Column(name = "sms_reminders")
    private Boolean smsReminders;

    /** Rebooking nudges and offers by text (marketing; needs its own consent). */
    @Column(name = "sms_offers")
    private Boolean smsOffers;

    /** A weekly tip from the person's care plan, in the app only (never by text). */
    @Column(name = "weekly_tips")
    private Boolean weeklyTips;

    /** When the person last turned a text option on, and for which number (proof of consent). */
    @Column(name = "sms_consent_at")
    private LocalDateTime smsConsentAt;

    @Column(name = "sms_consent_phone", length = 20)
    private String smsConsentPhone;

    // ---- Marketing from businesses (email, WhatsApp). Texts use sms_offers above. ----
    /** Offers and news by email from businesses the person visited. Null means yes (they can unsubscribe any time). */
    @Column(name = "email_offers")
    private Boolean emailOffers;

    /** Offers by WhatsApp: needs its own recorded opt-in, like texts. */
    @Column(name = "whatsapp_offers")
    private Boolean whatsappOffers;

    @Column(name = "whatsapp_consent_at")
    private LocalDateTime whatsappConsentAt;

    @Column(name = "whatsapp_consent_phone", length = 20)
    private String whatsappConsentPhone;

    /** Birthday as month and day ("MM-DD"), optional, for birthday wishes and offers. */
    @Column(name = "birthday_md", length = 5)
    private String birthdayMd;

    /** Sign in with Apple refresh token, kept only so it can be revoked when the account is deleted. */
    @Column(name = "apple_refresh_token", length = 512)
    private String appleRefreshToken;

    /** Set when the person deleted their account; the row stays only as an anonymous placeholder. */
    @Column(name = "deleted_at")
    private LocalDateTime deletedAt;

    /** When the password was last reset; sign-ins from before this stop working (other devices are signed out). */
    @Column(name = "password_changed_at")
    private LocalDateTime passwordChangedAt;

    public boolean wantsSmsReminders() {
        return Boolean.TRUE.equals(smsReminders);
    }

    public boolean wantsSmsOffers() {
        return Boolean.TRUE.equals(smsOffers);
    }

    public boolean wantsEmailOffers() {
        return !Boolean.FALSE.equals(emailOffers);
    }

    public boolean wantsWhatsappOffers() {
        return Boolean.TRUE.equals(whatsappOffers);
    }

    public boolean wantsWeeklyTips() {
        return Boolean.TRUE.equals(weeklyTips);
    }

    @PrePersist
    protected void onCreate() {
        if (this.createdAt == null) {
            this.createdAt = LocalDateTime.now();
        }
        if (this.activeRole == null && this.roles != null && !this.roles.isEmpty()) {
            this.activeRole = this.roles.iterator().next();
        }
    }

    public void addRole(Role role) {
        if (this.roles == null) {
            this.roles = new HashSet<>();
        }
        this.roles.add(role);
        if (this.activeRole == null) {
            this.activeRole = role;
        }
    }

    public boolean hasRole(Role role) {
        return this.roles != null && this.roles.contains(role);
    }
}
