package com.vela.mail;

import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDateTime;

/**
 * An email the app sends, editable by the admin. Placeholders like {{name}} and {{resetLink}} are filled in
 * when the email is sent (values are HTML-escaped in the HTML body).
 */
@Entity
@Table(name = "email_template", uniqueConstraints = @UniqueConstraint(name = "uk_email_template_code", columnNames = "code"))
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class EmailTemplate {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** Fixed code the app uses, for example PASSWORD_RESET. */
    @Column(nullable = false, length = 60)
    private String code;

    @Column(nullable = false, length = 120)
    private String name;

    @Column(length = 400)
    private String description;

    @Column(nullable = false, length = 300)
    private String subject;

    /** Up to 200,000 characters (MySQL creates MEDIUMTEXT). */
    @Column(name = "body_html", length = EmailService.BODY_COLUMN_LENGTH)
    private String bodyHtml;

    @Column(name = "body_text", length = EmailService.BODY_COLUMN_LENGTH)
    private String bodyText;

    /** The placeholders this email can use, comma-separated (shown to the admin). */
    @Column(length = 400)
    private String variables;

    /** True once the admin changed it (so app updates never overwrite their wording). */
    @Column(name = "customized")
    private Boolean customized;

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
