package com.vela.notify;

import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDateTime;

/** A phone's Firebase Cloud Messaging token for a signed-in person. */
@Entity
@Table(name = "push_tokens", indexes = @Index(name = "idx_push_user", columnList = "user_id"))
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class PushToken {

    @Id
    @Column(length = 255)
    private String token;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    /** ANDROID or IOS */
    @Column(length = 10)
    private String platform;

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;

    @PrePersist
    @PreUpdate
    void touch() {
        updatedAt = LocalDateTime.now();
    }
}
