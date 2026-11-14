package com.vela.mail;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** A studio's own email settings (optional, set by the admin). Its people's emails are sent through these. */
@Entity
@Table(name = "studio_email_settings")
@Getter
@Setter
@NoArgsConstructor
public class StudioEmailSettings extends SmtpFields {

    @Id
    @Column(name = "salon_id")
    private Long salonId;

    static StudioEmailSettings empty(Long salonId) {
        StudioEmailSettings s = new StudioEmailSettings();
        s.setSalonId(salonId);
        s.setEnabled(false);
        s.setPort(587);
        s.setSecurity(EmailSettings.Security.STARTTLS);
        return s;
    }
}
