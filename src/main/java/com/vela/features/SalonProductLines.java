package com.vela.features;

import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDateTime;

/** The professional color and product lines a salon or school carries (used by the AI and the plan form). */
@Entity
@Table(name = "salon_product_lines")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class SalonProductLines {

    @Id
    @Column(name = "salon_id")
    private Long salonId;

    /** JSON array of {brand, line, category}. */
    @Lob
    @Column(name = "items_json", nullable = false, columnDefinition = "LONGTEXT")
    private String itemsJson;

    @Column(name = "updated_by", length = 160)
    private String updatedBy;

    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

    @PrePersist
    @PreUpdate
    void touch() {
        updatedAt = LocalDateTime.now();
    }
}
