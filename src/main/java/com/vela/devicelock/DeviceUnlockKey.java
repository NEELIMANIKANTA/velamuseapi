package com.vela.devicelock;

import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDateTime;

/**
 * Lets a phone with app lock turned on sign back in after the person unlocks it with their fingerprint, face or
 * phone passcode. The phone keeps the key in its secure storage; only a hash is stored here. One key per person and
 * device, replaced on every use.
 */
@Entity
@Table(name = "device_unlock_key", indexes = {
        @Index(name = "idx_duk_hash", columnList = "key_hash", unique = true),
        @Index(name = "idx_duk_user_device", columnList = "user_id,device_unique_id")})
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class DeviceUnlockKey {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(name = "device_unique_id", nullable = false, length = 100)
    private String deviceUniqueId;

    /** SHA-256 of the key (hex). */
    @Column(name = "key_hash", nullable = false, length = 64)
    private String keyHash;

    /** When app lock was turned on; a password change after this ends the key. */
    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    @Column(name = "last_used_at", nullable = false)
    private LocalDateTime lastUsedAt;
}
