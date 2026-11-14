package com.vela.home;

import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDateTime;

/**
 * One item on a client's inspiration board: a photo they uploaded (stored privately) or a look they saved
 * from the style gallery. Their stylist sees the board during the consultation.
 */
@Entity
@Table(name = "client_inspiration", indexes = @Index(name = "idx_insp_client", columnList = "client_user_id"))
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ClientInspiration {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "client_user_id", nullable = false)
    private Long clientUserId;

    /** PHOTO (uploaded) or LOOK (saved from the gallery). */
    @Column(nullable = false, length = 10)
    private String kind;

    /** PHOTO: where the file is stored (never shown; served through signed links). */
    @Column(name = "storage_key", length = 200)
    private String storageKey;

    @Column(name = "content_type", length = 40)
    private String contentType;

    @Column(name = "size_bytes")
    private Long sizeBytes;

    /** LOOK: the gallery look. */
    @Column(name = "look_id")
    private Long lookId;

    @Column(length = 200)
    private String note;

    @Column(name = "created_at")
    private LocalDateTime createdAt;

    @PrePersist
    void created() {
        createdAt = LocalDateTime.now();
    }
}
