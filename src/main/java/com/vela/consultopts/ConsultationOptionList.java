package com.vela.consultopts;

import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDateTime;

/** An admin's edited version of one choice list in consultation steps 1-6 (defaults live in ConsultationOptionDefaults). */
@Entity
@Table(name = "consultation_option_list")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ConsultationOptionList {

    @Id
    @Column(name = "list_key", length = 80)
    private String listKey;

    /** JSON array of {label, risk?, desc?} */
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
