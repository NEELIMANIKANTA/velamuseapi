package com.vela.academy;

import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDateTime;

/** One uploaded video (a lesson or a student's practice clip). The bytes live in the {@link VideoStore}. */
@Entity
@Table(name = "academy_videos", indexes = @Index(name = "idx_video_salon", columnList = "salon_id"))
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class VideoAsset {

    /** LESSON / PRACTICE videos, FILE = a lesson document or picture, PHOTO = a practice photo. */
    public enum Kind { LESSON, PRACTICE, FILE, PHOTO, COURSE_VIDEO, COURSE_FILE }

    @Id
    @Column(length = 36)
    private String id;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 12)
    private Kind kind;

    /** null = platform-wide (uploaded by an admin with no salon). */
    @Column(name = "salon_id")
    private Long salonId;

    @Column(name = "owner_user_id", nullable = false)
    private Long ownerUserId;

    @Column(name = "content_type", nullable = false, length = 60)
    private String contentType;

    @Column(name = "size_bytes", nullable = false)
    private Long sizeBytes;

    /** Original file name, shown for lesson files ("Roller set handout.pdf"). */
    @Column(name = "file_name", length = 200)
    private String fileName;

    @Column(name = "duration_seconds")
    private Integer durationSeconds;

    @Column(name = "storage_key", nullable = false, length = 200)
    private String storageKey;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @PrePersist
    void prePersist() {
        if (createdAt == null) createdAt = LocalDateTime.now();
    }
}
