package com.vela.home;

import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDateTime;

/**
 * A package of services. BUNDLE: several services in one visit for one price. PREPAID: a set of visits bought
 * upfront and used one at a time. salonId null = offered at every studio (admins only).
 */
@Entity
@Table(name = "service_package", indexes = @Index(name = "idx_package_salon", columnList = "salon_id"))
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ServicePackage {

    public enum Kind { BUNDLE, PREPAID }

    /** Stored as plain text (no database list of allowed values). */
    public static class KindText extends com.vela.config.EnumText<Kind> {
        public KindText() {
            super(Kind.class);
        }
    }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "salon_id")
    private Long salonId;

    @Column(nullable = false, length = 80)
    private String name;

    @Column(length = 600)
    private String description;

    @Column(name = "image_url", length = 500)
    private String imageUrl;

    @Convert(converter = KindText.class)
    @Column(nullable = false, length = 10)
    private Kind kind;

    /** The services and how many of each, as "serviceId:quantity,serviceId:quantity". */
    @Column(nullable = false, length = 500)
    private String items;

    /** Package price in dollars. */
    @Column(nullable = false)
    private Double price;

    /** PREPAID: days the visits can be used after buying (null = no end). */
    @Column(name = "valid_days")
    private Integer validDays;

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
