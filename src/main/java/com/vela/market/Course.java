package com.vela.market;

import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDateTime;

/** A marketplace course with a category, sub-category, level and numbered steps. educatorId null = Vela Muse. */
@Entity
@Table(name = "market_courses")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class Course {
    public enum Status { DRAFT, IN_REVIEW, PUBLISHED, SENT_BACK, ARCHIVED }

    /** FREE: everyone. PLAN: people whose plan includes marketplace courses. PAID: bought one at a time. */
    public enum Access { FREE, PLAN, PAID }

    public enum Level { BEGINNER, INTERMEDIATE, ADVANCED }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 150)
    private String title;

    @Column(length = 300)
    private String summary;

    @Column(length = 4000)
    private String description;

    @Column(name = "category_id")
    private Long categoryId;

    @Column(name = "sub_category_id")
    private Long subCategoryId;

    @Enumerated(EnumType.STRING)
    @Column(length = 12)
    private Level level;

    /** A picture (COURSE_FILE media) shown on the course card. */
    @Column(name = "cover_id", length = 36)
    private String coverId;

    @Column(name = "educator_id")
    private Long educatorId;

    @Column(name = "created_by_user_id", nullable = false)
    private Long createdByUserId;

    @Column(name = "created_by_name", length = 120)
    private String createdByName;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    private Status status;

    @Column(name = "review_note", length = 1000)
    private String reviewNote;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 6)
    private Access access;

    private Double price;

    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

    @Column(name = "published_at")
    private LocalDateTime publishedAt;

    @Column(name = "created_at")
    private LocalDateTime createdAt;

    @PrePersist
    void onCreate() {
        if (createdAt == null) createdAt = LocalDateTime.now();
        updatedAt = LocalDateTime.now();
    }

    @PreUpdate
    void onUpdate() {
        updatedAt = LocalDateTime.now();
    }
}
