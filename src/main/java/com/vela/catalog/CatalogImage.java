package com.vela.catalog;

import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDateTime;

/** A service photo uploaded by salon staff. Bytes live in the video store (SeaweedFS or local folder). */
@Entity
@Table(name = "catalog_images")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class CatalogImage {

    @Id
    @Column(length = 36)
    private String id;

    @Column(name = "storage_key", nullable = false, length = 120)
    private String storageKey;

    @Column(name = "content_type", nullable = false, length = 40)
    private String contentType;

    @Column(name = "size_bytes", nullable = false)
    private Long sizeBytes;

    @Column(name = "uploaded_by")
    private Long uploadedBy;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @PrePersist
    void prePersist() {
        if (createdAt == null) createdAt = LocalDateTime.now();
    }
}
