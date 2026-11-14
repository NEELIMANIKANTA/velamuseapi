package com.vela.mail;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/** The mail server details shared by the Vela Muse default and each studio's own email settings. */
@MappedSuperclass
@Getter
@Setter
public abstract class SmtpFields {

    @Column(name = "enabled")
    private Boolean enabled;

    @Column(length = 200)
    private String host;

    @Column
    private Integer port;

    @Convert(converter = EmailSettings.SecurityText.class)
    @Column(length = 10)
    private EmailSettings.Security security;

    @Column(length = 200)
    private String username;

    /** Encrypted (SecretBox). */
    @Column(name = "password_enc", length = 1000)
    private String passwordEnc;

    @Column(name = "from_address", length = 200)
    private String fromAddress;

    @Column(name = "from_name", length = 100)
    private String fromName;

    @Column(name = "reply_to", length = 200)
    private String replyTo;

    @Column(name = "updated_by", length = 160)
    private String updatedBy;

    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

    @PrePersist
    @PreUpdate
    void touch() {
        updatedAt = LocalDateTime.now();
    }

    /** Turned on, with a server and a from address. */
    public boolean usable() {
        return Boolean.TRUE.equals(enabled) && host != null && !host.isBlank() && fromAddress != null && !fromAddress.isBlank();
    }
}
