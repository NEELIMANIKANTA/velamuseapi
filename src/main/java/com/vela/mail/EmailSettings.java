package com.vela.mail;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** The Vela Muse default email settings (one row, set by the admin). Studios without their own settings use these. */
@Entity
@Table(name = "email_settings")
@Getter
@Setter
@NoArgsConstructor
public class EmailSettings extends SmtpFields {

    public static final long SINGLETON_ID = 1L;

    /** STARTTLS (usually port 587), SSL (usually 465) or NONE (local test servers only). */
    public enum Security { STARTTLS, SSL, NONE }

    /** Stored as plain text (no database list of allowed values). */
    public static class SecurityText extends com.vela.config.EnumText<Security> {
        public SecurityText() {
            super(Security.class);
        }
    }

    @Id
    private Long id;

    static EmailSettings empty() {
        EmailSettings s = new EmailSettings();
        s.setId(SINGLETON_ID);
        s.setEnabled(false);
        s.setPort(587);
        s.setSecurity(Security.STARTTLS);
        return s;
    }
}
