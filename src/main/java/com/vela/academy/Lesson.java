package com.vela.academy;

import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDateTime;

/** A lesson in a salon's video library. */
@Entity
@Table(name = "academy_lessons", indexes = @Index(name = "idx_lesson_salon", columnList = "salon_id"))
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class Lesson {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** null = platform-wide lesson from an admin, visible to every salon. */
    @Column(name = "salon_id")
    private Long salonId;

    @Column(nullable = false, length = 150)
    private String title;

    @Column(length = 1000)
    private String description;

    /** The lesson video; null for a lesson that is files only. */
    @Column(name = "video_id", length = 36)
    private String videoId;

    /** Lesson files (PDFs, pictures, slides, documents): academy_videos ids of kind FILE, comma separated, in order. */
    @Column(name = "file_ids", length = 1000)
    private String fileIds;

    public java.util.List<String> fileIdList() {
        if (fileIds == null || fileIds.isBlank()) return java.util.List.of();
        return java.util.Arrays.stream(fileIds.split(",")).map(String::trim).filter(x -> !x.isEmpty()).toList();
    }

    @Column(name = "created_by_user_id", nullable = false)
    private Long createdByUserId;

    @Column(name = "created_by_name", length = 150)
    private String createdByName;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @PrePersist
    void prePersist() {
        if (createdAt == null) createdAt = LocalDateTime.now();
    }
}
