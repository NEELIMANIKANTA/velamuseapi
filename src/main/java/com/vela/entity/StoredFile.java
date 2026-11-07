package com.vela.entity;

import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDateTime;

@Entity
@Table(name = "stored_files", indexes = {
    @Index(name = "idx_stored_files_file_id", columnList = "file_id", unique = true),
    @Index(name = "idx_stored_files_object_key", columnList = "object_key"),
    @Index(name = "idx_stored_files_user_id", columnList = "uploaded_by_user_id"),
    @Index(name = "idx_stored_files_salon_id", columnList = "salon_id")
})
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class StoredFile {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id")
    private Long id;

    // Stable, non-guessable UUID for external / client reference: /api/v1/storage/{fileId}
    @Column(name = "file_id", nullable = false, unique = true, length = 64)
    private String fileId;

    // S3 Object Key in SeaweedFS: e.g. avatars/1/2026/10/uuid_filename.jpg
    @Column(name = "object_key", nullable = false, length = 500)
    private String objectKey;

    @Column(name = "bucket_name", nullable = false, length = 120)
    private String bucketName;

    @Column(name = "original_filename", length = 255)
    private String originalFilename;

    @Column(name = "content_type", nullable = false, length = 100)
    private String contentType;

    @Column(name = "file_size", nullable = false)
    private Long fileSize;

    @Enumerated(EnumType.STRING)
    @Column(name = "file_category", nullable = false, length = 40)
    private FileCategory fileCategory;

    @Column(name = "is_public", nullable = false)
    @Builder.Default
    private Boolean isPublic = true;

    @Column(name = "uploaded_by_user_id")
    private Long uploadedByUserId;

    @Column(name = "salon_id")
    private Long salonId; // School / Studio tenant boundary

    @Column(name = "created_at", updatable = false)
    private LocalDateTime createdAt;

    @PrePersist
    protected void onCreate() {
        if (this.createdAt == null) {
            this.createdAt = LocalDateTime.now();
        }
        if (this.isPublic == null) {
            this.isPublic = true;
        }
    }
}
