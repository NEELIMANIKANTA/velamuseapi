package com.vela.home;

import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDateTime;

/** A hairstyle picture in the built-in style gallery. salonId null = shown at every studio (admins only). */
@Entity
@Table(name = "style_look", indexes = @Index(name = "idx_look_salon", columnList = "salon_id"))
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class StyleLook {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "salon_id")
    private Long salonId;

    @Column(nullable = false, length = 80)
    private String title;

    @Column(name = "image_url", nullable = false, length = 500)
    private String imageUrl;

    /** One of StyleGalleryService.CATEGORIES. */
    @Column(nullable = false, length = 40)
    private String category;

    /** Women, Men or Unisex. */
    @Column(nullable = false, length = 10)
    private String audience;

    /** Short, Medium, Long or Any. */
    @Column(length = 10)
    private String length;

    /** Comma-separated words people may search for (e.g. "balayage, honey, face-framing"). */
    @Column(length = 300)
    private String tags;

    @Column(length = 400)
    private String description;

    @Column(name = "active")
    private Boolean active;

    @Column(name = "sort_order")
    private Integer sortOrder;

    @Column(name = "created_by")
    private Long createdBy;

    @Column(name = "created_at")
    private LocalDateTime createdAt;

    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

    @PrePersist
    void created() {
        createdAt = LocalDateTime.now();
        updatedAt = createdAt;
    }

    @PreUpdate
    void touch() {
        updatedAt = LocalDateTime.now();
    }
}
