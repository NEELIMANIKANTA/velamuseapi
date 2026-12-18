package com.vela.mail;

import com.vela.billing.SecretBox;
import com.vela.security.AccessRules;
import jakarta.mail.Message;
import jakarta.mail.Session;
import jakarta.mail.Transport;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeBodyPart;
import jakarta.mail.internet.MimeMessage;
import jakarta.mail.internet.MimeMultipart;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Sends the app's emails through the admin's SMTP provider, using editable templates from the database.
 * Sending happens in the background so a slow mail server never slows a request (or reveals anything by timing).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class EmailService {

    public static final String PASSWORD_RESET = "PASSWORD_RESET";
    public static final String PASSWORD_CHANGED = "PASSWORD_CHANGED";
    public static final String TEST_EMAIL = "TEST_EMAIL";
    public static final String CONSULTATION_SUMMARY = "CONSULTATION_SUMMARY";
    public static final String BUSINESS_MESSAGE = "BUSINESS_MESSAGE";
    public static final String STUDENT_WELCOME = "STUDENT_WELCOME";
    public static final String SCHOOL_INVITE = "SCHOOL_INVITE";
    public static final String JOIN_CODE = "JOIN_CODE";
    public static final String JOIN_APPROVED = "JOIN_APPROVED";
    public static final String JOIN_DECLINED = "JOIN_DECLINED";

    /** Length of the template body columns (above 65,535, so MySQL uses MEDIUMTEXT). */
    public static final int BODY_COLUMN_LENGTH = 200_000;

    private static final Pattern VAR = Pattern.compile("\\{\\{\\s*([a-zA-Z][a-zA-Z0-9_]*)\\s*}}");
    private static final Pattern EMAIL = Pattern.compile("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$");

    private final EmailSettingsRepository settingsRepo;
    private final EmailTemplateRepository templates;
    private final SecretBox box;
    private final StudioEmailSettingsRepository studioRepo;
    private final com.vela.repository.SalonRepository salons;
    private final AccessRules access;
    private final org.springframework.jdbc.core.JdbcTemplate jdbc;
    private final ExecutorService pool = Executors.newFixedThreadPool(2, r -> {
        Thread t = new Thread(r, "email-sender");
        t.setDaemon(true);
        return t;
    });

    // ------------------------------------------------------------------ default templates

    record Default(String code, String name, String description, String subject, String html, String text, String variables) {
    }

    static final List<Default> DEFAULTS = List.of(
            new Default(PASSWORD_RESET, "Password reset",
                    "Sent when someone asks to reset their password. The link works once and expires.",
                    "Reset your {{appName}} password",
                    """
                    <div style="font-family:Arial,Helvetica,sans-serif;max-width:520px;margin:0 auto;color:#241C16">
                      <h2 style="font-family:Georgia,serif;font-weight:600">Reset your password</h2>
                      <p>Hi {{name}},</p>
                      <p>We got a request to reset the password for your {{appName}} account. Tap the button to choose a new one.
                         The link works once and expires in {{minutes}} minutes.</p>
                      <p style="margin:28px 0"><a href="{{resetLink}}" style="background:#241C16;color:#ffffff;padding:12px 22px;border-radius:999px;text-decoration:none;font-weight:bold">Choose a new password</a></p>
                      <p style="font-size:13px;color:#6B5E52">If the button doesn't work, copy this link into your browser:<br>{{resetLink}}</p>
                      <p style="font-size:13px;color:#6B5E52">Didn't ask for this? You can ignore this email; your password stays the same.</p>
                      <p style="font-size:13px;color:#6B5E52">{{appName}} · {{supportEmail}}</p>
                    </div>""",
                    """
                    Hi {{name}},

                    We got a request to reset the password for your {{appName}} account.
                    Choose a new password here (the link works once and expires in {{minutes}} minutes):
                    {{resetLink}}

                    Didn't ask for this? You can ignore this email; your password stays the same.

                    {{appName}} · {{supportEmail}}""",
                    "name,email,resetLink,minutes,appName,supportEmail"),
            new Default(PASSWORD_CHANGED, "Password changed",
                    "Sent after a password is changed with a reset link, so the person knows.",
                    "Your {{appName}} password was changed",
                    """
                    <div style="font-family:Arial,Helvetica,sans-serif;max-width:520px;margin:0 auto;color:#241C16">
                      <h2 style="font-family:Georgia,serif;font-weight:600">Your password was changed</h2>
                      <p>Hi {{name}},</p>
                      <p>The password for your {{appName}} account was just changed, and you were signed out on your other devices.</p>
                      <p>If this wasn't you, contact us right away at {{supportEmail}}.</p>
                      <p style="font-size:13px;color:#6B5E52">{{appName}}</p>
                    </div>""",
                    """
                    Hi {{name}},

                    The password for your {{appName}} account was just changed, and you were signed out on your other devices.
                    If this wasn't you, contact us right away at {{supportEmail}}.

                    {{appName}}""",
                    "name,email,appName,supportEmail"),
            new Default(TEST_EMAIL, "Test email",
                    "Sent by the \"Send test email\" button on the Email settings page.",
                    "{{appName}} test email",
                    """
                    <div style="font-family:Arial,Helvetica,sans-serif;max-width:520px;margin:0 auto;color:#241C16">
                      <h2 style="font-family:Georgia,serif;font-weight:600">Email is working</h2>
                      <p>This test email from {{appName}} arrived, so password reset emails will reach people too.</p>
                    </div>""",
                    """
                    Email is working.
                    This test email from {{appName}} arrived, so password reset emails will reach people too.""",
                    "appName"),
            new Default(CONSULTATION_SUMMARY, "Consultation summary",
                    "Sent when a stylist emails a client the summary of their signed consultation. The link expires.",
                    "Your consultation summary from {{salonName}}",
                    """
                    <div style="font-family:Arial,Helvetica,sans-serif;max-width:520px;margin:0 auto;color:#241C16">
                      <h2 style="font-family:Georgia,serif;font-weight:600">Your consultation summary</h2>
                      <p>Hi {{name}},</p>
                      <p>Thank you for your visit to {{salonName}} on {{date}}. Here is the plan we agreed for {{services}}.</p>
                      <p style="white-space:pre-line">{{clientSummary}}</p>
                      <p style="margin:28px 0"><a href="{{summaryLink}}" style="background:#241C16;color:#ffffff;padding:12px 22px;border-radius:999px;text-decoration:none;font-weight:bold">See your full summary</a></p>
                      <p style="font-size:13px;color:#6B5E52">You can print it or save it as a PDF from that page. The link works for {{days}} days.<br>{{summaryLink}}</p>
                      <p style="font-size:13px;color:#6B5E52">{{salonName}} · {{appName}}</p>
                    </div>""",
                    """
                    Hi {{name}},

                    Thank you for your visit to {{salonName}} on {{date}}. Here is the plan we agreed for {{services}}.

                    {{clientSummary}}

                    See your full summary (you can print it or save it as a PDF; the link works for {{days}} days):
                    {{summaryLink}}

                    {{salonName}} · {{appName}}""",
                    "name,salonName,date,services,clientSummary,summaryLink,days,appName,supportEmail"),
            new Default(BUSINESS_MESSAGE, "Announcement or reminder",
                    "Sent when a school or salon emails an announcement or reminder to its staff and students.",
                    "{{title}}",
                    """
                    <div style="font-family:Arial,Helvetica,sans-serif;max-width:520px;margin:0 auto;color:#241C16">
                      <h2 style="font-family:Georgia,serif;font-weight:600">{{title}}</h2>
                      <p>Hi {{name}},</p>
                      <p style="white-space:pre-line">{{message}}</p>
                      <p style="font-size:13px;color:#6B5E52">From {{senderName}} at {{salonName}}. You can also read it in the {{appName}} app.</p>
                    </div>""",
                    """
                    Hi {{name}},

                    {{message}}

                    From {{senderName}} at {{salonName}}. You can also read it in the {{appName}} app.""",
                    "name,title,message,senderName,salonName,appName,supportEmail"),
            new Default(SCHOOL_INVITE, "Invite to another school",
                    "Sent when a school invites someone who already has an account. They join only if they accept.",
                    "{{salonName}} invited you to join them on {{appName}}",
                    """
                    <div style="font-family:Arial,Helvetica,sans-serif;max-width:520px;margin:0 auto;color:#241C16">
                      <h2 style="font-family:Georgia,serif;font-weight:600">Join {{salonName}}</h2>
                      <p>Hi {{name}},</p>
                      <p>{{inviterName}} invited you to join {{salonName}} on {{appName}} as {{roleName}}. You keep the same sign-in, and your other schools stay as they are.</p>
                      <p style="margin:28px 0"><a href="{{inviteLink}}" style="background:#241C16;color:#ffffff;padding:12px 22px;border-radius:999px;text-decoration:none;font-weight:bold">See the invite</a></p>
                      <p style="font-size:13px;color:#6B5E52">You can also accept it in the {{appName}} app. If you weren't expecting this, you can decline it or ignore this email.<br>If the button doesn't work, copy this link into your browser:<br>{{inviteLink}}</p>
                      <p style="font-size:13px;color:#6B5E52">{{salonName}} · {{appName}}</p>
                    </div>""",
                    """
                    Hi {{name}},

                    {{inviterName}} invited you to join {{salonName}} on {{appName}} as {{roleName}}. You keep the same sign-in, and your other schools stay as they are.

                    See the invite: {{inviteLink}}

                    You can also accept it in the {{appName}} app. If you weren't expecting this, you can decline it or ignore this email.""",
                    "name,inviterName,salonName,roleName,inviteLink,appName,supportEmail"),
            new Default(STUDENT_WELCOME, "Welcome, new student",
                    "Sent when a school adds a student (one by one or from a file). The student chooses a password with the link.",
                    "Welcome to {{salonName}} on {{appName}}",
                    """
                    <div style="font-family:Arial,Helvetica,sans-serif;max-width:520px;margin:0 auto;color:#241C16">
                      <h2 style="font-family:Georgia,serif;font-weight:600">Welcome to {{salonName}}</h2>
                      <p>Hi {{name}},</p>
                      <p>{{salonName}} has added you as a student on {{appName}}. Here you'll see your lessons, log your practice and hours, and hear from your instructors.</p>
                      <p>Choose a password to sign in. The link works once, for {{days}} days.</p>
                      <p style="margin:28px 0"><a href="{{setPasswordLink}}" style="background:#241C16;color:#ffffff;padding:12px 22px;border-radius:999px;text-decoration:none;font-weight:bold">Choose my password</a></p>
                      <p style="font-size:13px;color:#6B5E52">Your email for signing in: {{email}}<br>If the button doesn't work, copy this link into your browser:<br>{{setPasswordLink}}</p>
                      <p style="font-size:13px;color:#6B5E52">If the link has expired, use "Forgot password" on the sign-in page, or ask your school.</p>
                      <p style="font-size:13px;color:#6B5E52">{{salonName}} · {{appName}}</p>
                    </div>""",
                    """
                    Hi {{name}},

                    {{salonName}} has added you as a student on {{appName}}. Here you'll see your lessons, log your practice and hours, and hear from your instructors.

                    Choose a password to sign in (the link works once, for {{days}} days):
                    {{setPasswordLink}}

                    Your email for signing in: {{email}}
                    If the link has expired, use "Forgot password" on the sign-in page, or ask your school.

                    {{salonName}} · {{appName}}""",
                    "name,email,salonName,setPasswordLink,days,appName,supportEmail"),
            new Default(JOIN_CODE, "Student sign-up code",
                    "Sent when someone signs up with a school's student registration link, to check the email is theirs.",
                    "Your {{salonName}} sign-up code: {{code}}",
                    """
                    <div style="font-family:Arial,Helvetica,sans-serif;max-width:520px;margin:0 auto;color:#241C16">
                      <h2 style="font-family:Georgia,serif;font-weight:600">Your sign-up code</h2>
                      <p>Use this code to finish signing up as a student at {{salonName}}:</p>
                      <p style="font-size:30px;letter-spacing:6px;font-weight:bold;margin:20px 0">{{code}}</p>
                      <p style="font-size:13px;color:#6B5E52">It works for {{minutes}} minutes. Didn't ask for this? You can ignore this email.</p>
                      <p style="font-size:13px;color:#6B5E52">{{salonName}} · {{appName}}</p>
                    </div>""",
                    """
                    Use this code to finish signing up as a student at {{salonName}}: {{code}}

                    It works for {{minutes}} minutes. Didn't ask for this? You can ignore this email.

                    {{salonName}} · {{appName}}""",
                    "code,minutes,salonName,appName,supportEmail"),
            new Default(JOIN_APPROVED, "Student sign-up approved",
                    "Sent when a school approves someone who signed up with its student registration link.",
                    "You're in: {{salonName}} on {{appName}}",
                    """
                    <div style="font-family:Arial,Helvetica,sans-serif;max-width:520px;margin:0 auto;color:#241C16">
                      <h2 style="font-family:Georgia,serif;font-weight:600">You're in</h2>
                      <p>Hi {{name}},</p>
                      <p>{{salonName}} approved your sign-up. Sign in to {{appName}} with {{email}} and the password you chose.</p>
                      <p style="margin:28px 0"><a href="{{signInLink}}" style="background:#241C16;color:#ffffff;padding:12px 22px;border-radius:999px;text-decoration:none;font-weight:bold">Sign in</a></p>
                      <p style="font-size:13px;color:#6B5E52">{{salonName}} · {{appName}}</p>
                    </div>""",
                    """
                    Hi {{name}},

                    {{salonName}} approved your sign-up. Sign in to {{appName}} with {{email}} and the password you chose:
                    {{signInLink}}

                    {{salonName}} · {{appName}}""",
                    "name,email,salonName,signInLink,appName,supportEmail"),
            new Default(JOIN_DECLINED, "Student sign-up not approved",
                    "Sent when a school doesn't approve someone who signed up with its student registration link.",
                    "Your sign-up at {{salonName}}",
                    """
                    <div style="font-family:Arial,Helvetica,sans-serif;max-width:520px;margin:0 auto;color:#241C16">
                      <h2 style="font-family:Georgia,serif;font-weight:600">About your sign-up</h2>
                      <p>Hi {{name}},</p>
                      <p>{{salonName}} didn't approve your student sign-up.</p>
                      <p style="white-space:pre-line">{{reason}}</p>
                      <p style="font-size:13px;color:#6B5E52">Questions? Contact the school directly.</p>
                      <p style="font-size:13px;color:#6B5E52">{{salonName}} · {{appName}}</p>
                    </div>""",
                    """
                    Hi {{name}},

                    {{salonName}} didn't approve your student sign-up.
                    {{reason}}

                    Questions? Contact the school directly.

                    {{salonName}} · {{appName}}""",
                    "name,salonName,reason,appName,supportEmail")
    );

    /**
     * On start: makes the template body columns big enough (older databases got small ones), then adds any missing
     * default templates (never changes ones that already exist). Problems are logged and never stop the app starting.
     */
    @EventListener(ApplicationReadyEvent.class)
    public void ensureTemplates() {
        widenBodyColumns();
        for (Default d : DEFAULTS) {
            try {
                if (templates.findByCode(d.code()).isEmpty()) {
                    templates.save(EmailTemplate.builder().code(d.code()).name(d.name()).description(d.description())
                            .subject(d.subject()).bodyHtml(d.html()).bodyText(d.text()).variables(d.variables())
                            .customized(false).updatedBy("system").build());
                }
            } catch (RuntimeException e) {
                log.error("Could not add the default email template {}: {}", d.code(), e.getMessage());
            }
        }
    }

    /** MySQL: turns small text columns (from an earlier version) into MEDIUMTEXT. */
    void widenBodyColumns() {
        for (String col : List.of("body_html", "body_text")) {
            try {
                List<Map<String, Object>> rows = jdbc.queryForList(
                        "SELECT DATA_TYPE AS t, CHARACTER_MAXIMUM_LENGTH AS len FROM INFORMATION_SCHEMA.COLUMNS "
                                + "WHERE TABLE_SCHEMA = DATABASE() AND UPPER(TABLE_NAME) = 'EMAIL_TEMPLATE' AND UPPER(COLUMN_NAME) = ?",
                        col.toUpperCase(Locale.ROOT));
                if (rows.isEmpty()) continue;
                String type = String.valueOf(rows.get(0).get("t")).toLowerCase(Locale.ROOT);
                Object lenObj = rows.get(0).get("len");
                long len = lenObj instanceof Number n ? n.longValue() : 0;
                boolean small = (type.equals("tinytext") || type.equals("text") || type.equals("varchar")) && len < 100_000;
                if (small) {
                    jdbc.execute("ALTER TABLE email_template MODIFY COLUMN " + col + " MEDIUMTEXT NULL");
                    log.info("Widened email_template.{} to MEDIUMTEXT", col);
                }
            } catch (Exception e) {
                log.warn("Could not check or widen email_template.{}: {}", col, e.getMessage());
            }
        }
    }

    // ------------------------------------------------------------------ settings (admin): default + studios

    EmailSettings settings() {
        return settingsRepo.findById(EmailSettings.SINGLETON_ID).orElseGet(EmailSettings::empty);
    }

    /** The account a studio's people get email from: the studio's own when it's set up, otherwise the default. */
    SmtpFields senderFor(Long salonId) {
        if (salonId != null) {
            StudioEmailSettings own = studioRepo.findById(salonId).orElse(null);
            if (own != null && own.usable()) return own;
        }
        return settings();
    }

    /** The default email account can send. */
    @Transactional(readOnly = true)
    public boolean ready() {
        return settings().usable();
    }

    /** Email can reach this studio's people (its own account or the default). */
    @Transactional(readOnly = true)
    public boolean readyFor(Long salonId) {
        return senderFor(salonId).usable();
    }

    /** At least one account (default or any studio) can send. */
    @Transactional(readOnly = true)
    public boolean anyReady() {
        return ready() || studioRepo.findAll().stream().anyMatch(SmtpFields::usable);
    }

    Map<String, Object> view(SmtpFields s) {
        String pw = box.decrypt(s.getPasswordEnc());
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("enabled", Boolean.TRUE.equals(s.getEnabled()));
        m.put("host", s.getHost());
        m.put("port", s.getPort() == null ? 587 : s.getPort());
        m.put("security", s.getSecurity() == null ? EmailSettings.Security.STARTTLS : s.getSecurity());
        m.put("username", s.getUsername());
        m.put("hasPassword", !pw.isEmpty());
        m.put("passwordHint", pw.isEmpty() ? null : SecretBox.hint(pw));
        m.put("fromAddress", s.getFromAddress());
        m.put("fromName", s.getFromName());
        m.put("replyTo", s.getReplyTo());
        m.put("ready", s.usable());
        m.put("updatedBy", s.getUpdatedBy());
        m.put("updatedAt", s.getUpdatedAt());
        return m;
    }

    @Transactional(readOnly = true)
    public Map<String, Object> settingsView() {
        return view(settings());
    }

    public record SettingsInput(Boolean enabled, String host, Integer port, EmailSettings.Security security, String username,
                                String password, Boolean clearPassword, String fromAddress, String fromName, String replyTo) {
    }

    @Transactional
    public Map<String, Object> updateSettings(SettingsInput in) {
        EmailSettings s = settings();
        apply(s, in);
        settingsRepo.save(s);
        return view(s);
    }

    void apply(SmtpFields s, SettingsInput in) {
        if (in.host() != null) {
            String h = in.host().trim();
            if (!h.isEmpty() && !h.matches("[A-Za-z0-9.-]{1,200}")) throw new IllegalArgumentException("Enter the mail server name, like smtp.gmail.com");
            s.setHost(h.isEmpty() ? null : h);
        }
        if (in.port() != null) {
            if (in.port() < 1 || in.port() > 65535) throw new IllegalArgumentException("Enter a port between 1 and 65535 (usually 587 or 465).");
            s.setPort(in.port());
        }
        if (in.security() != null) s.setSecurity(in.security());
        if (in.username() != null) s.setUsername(in.username().isBlank() ? null : in.username().trim());
        if (Boolean.TRUE.equals(in.clearPassword())) s.setPasswordEnc(null);
        if (in.password() != null && !in.password().isEmpty()) s.setPasswordEnc(box.encrypt(in.password()));
        if (in.fromAddress() != null) {
            String f = in.fromAddress().trim();
            if (!f.isEmpty() && !EMAIL.matcher(f).matches()) throw new IllegalArgumentException("Enter the email address messages come from.");
            s.setFromAddress(f.isEmpty() ? null : f);
        }
        if (in.fromName() != null) s.setFromName(in.fromName().isBlank() ? null : in.fromName().trim());
        if (in.replyTo() != null) {
            String r = in.replyTo().trim();
            if (!r.isEmpty() && !EMAIL.matcher(r).matches()) throw new IllegalArgumentException("Enter a valid reply-to address, or leave it empty.");
            s.setReplyTo(r.isEmpty() ? null : r);
        }
        if (in.enabled() != null) {
            if (in.enabled() && (!notBlank(s.getHost()) || !notBlank(s.getFromAddress()))) {
                throw new IllegalArgumentException("Add the mail server and the from address before turning email on.");
            }
            s.setEnabled(in.enabled());
        }
        s.setUpdatedBy(access.current().getEmail());
    }

    /** Every studio: whether it has its own email account or uses the default. */
    @Transactional(readOnly = true)
    public List<Map<String, Object>> studios() {
        Map<Long, StudioEmailSettings> own = new HashMap<>();
        for (StudioEmailSettings x : studioRepo.findAll()) own.put(x.getSalonId(), x);
        boolean defaultReady = ready();
        List<Map<String, Object>> out = new ArrayList<>();
        for (com.vela.entity.Salon salon : salons.findAll()) {
            StudioEmailSettings x = own.get(salon.getSalonId());
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("salonId", salon.getSalonId());
            m.put("salonName", salon.getName());
            m.put("hasOwn", x != null);
            m.put("ownReady", x != null && x.usable());
            m.put("usesDefault", x == null || !x.usable());
            m.put("ready", (x != null && x.usable()) || defaultReady);
            m.put("fromAddress", x != null && x.usable() ? x.getFromAddress() : settings().getFromAddress());
            m.put("fromName", x != null && x.usable() ? x.getFromName() : settings().getFromName());
            out.add(m);
        }
        out.sort(Comparator.comparing(m -> String.valueOf(m.get("salonName")), String.CASE_INSENSITIVE_ORDER));
        return out;
    }

    @Transactional(readOnly = true)
    public Map<String, Object> studioView(Long salonId) {
        com.vela.entity.Salon salon = salons.findById(salonId).orElseThrow(() -> new IllegalArgumentException("Studio not found"));
        StudioEmailSettings x = studioRepo.findById(salonId).orElse(null);
        Map<String, Object> m = view(x != null ? x : StudioEmailSettings.empty(salonId));
        m.put("salonId", salonId);
        m.put("salonName", salon.getName());
        m.put("hasOwn", x != null);
        m.put("usesDefault", x == null || !x.usable());
        return m;
    }

    @Transactional
    public Map<String, Object> updateStudio(Long salonId, SettingsInput in) {
        salons.findById(salonId).orElseThrow(() -> new IllegalArgumentException("Studio not found"));
        StudioEmailSettings x = studioRepo.findById(salonId).orElseGet(() -> StudioEmailSettings.empty(salonId));
        apply(x, in);
        studioRepo.save(x);
        return studioView(salonId);
    }

    /** The studio goes back to the default account (its own details are deleted). */
    @Transactional
    public Map<String, Object> removeStudio(Long salonId) {
        studioRepo.findById(salonId).ifPresent(studioRepo::delete);
        return studioView(salonId);
    }

    /** Sends the test email right away (not in the background) so the admin sees any error. */
    @Transactional(readOnly = true)
    public Map<String, Object> sendTest(String to) {
        return test(settings(), to);
    }

    @Transactional(readOnly = true)
    public Map<String, Object> sendStudioTest(Long salonId, String to) {
        StudioEmailSettings x = studioRepo.findById(salonId)
                .orElseThrow(() -> new IllegalArgumentException("This studio uses the default email. Add its own details first."));
        return test(x, to);
    }

    Map<String, Object> test(SmtpFields s, String to) {
        if (to == null || !EMAIL.matcher(to.trim()).matches()) throw new IllegalArgumentException("Enter the email address to send the test to.");
        if (!notBlank(s.getHost()) || !notBlank(s.getFromAddress())) throw new IllegalArgumentException("Add the mail server and the from address first.");
        Rendered r = render(TEST_EMAIL, baseVars(s));
        try {
            deliver(s, to.trim(), r);
            return Map.of("sent", true, "message", "Test email sent to " + to.trim() + ". Check the inbox (and spam).");
        } catch (Exception e) {
            log.warn("Test email failed: {}", e.getMessage());
            return Map.of("sent", false, "message", "Couldn't send: " + friendly(e));
        }
    }

    // ------------------------------------------------------------------ templates (admin)

    @Transactional(readOnly = true)
    public List<Map<String, Object>> templateList() {
        return templates.findAllByOrderByNameAsc().stream().map(this::templateView).toList();
    }

    public record TemplateInput(String subject, String bodyHtml, String bodyText) {
    }

    @Transactional
    public Map<String, Object> saveTemplate(String code, TemplateInput in) {
        EmailTemplate t = templates.findByCode(code).orElseThrow(() -> new IllegalArgumentException("Template not found"));
        String subject = in.subject() == null ? "" : in.subject().trim();
        if (subject.isEmpty()) throw new IllegalArgumentException("Give the email a subject.");
        if (subject.length() > 300) throw new IllegalArgumentException("Keep the subject under 300 characters.");
        String html = in.bodyHtml() == null ? "" : in.bodyHtml();
        String text = in.bodyText() == null ? "" : in.bodyText();
        if (html.isBlank() && text.isBlank()) throw new IllegalArgumentException("Write the email body.");
        if (html.length() > 100_000 || text.length() > 50_000) throw new IllegalArgumentException("The email is too long.");
        if (PASSWORD_RESET.equals(code) && !(html + text).contains("{{resetLink}}")) {
            throw new IllegalArgumentException("Keep {{resetLink}} in the email, or people can't reset their password.");
        }
        Set<String> allowed = new HashSet<>(Arrays.asList(Objects.requireNonNullElse(t.getVariables(), "").split(",")));
        for (String used : varsIn(subject + html + text)) {
            if (!allowed.contains(used)) throw new IllegalArgumentException("{{" + used + "}} isn't available in this email. You can use: " + t.getVariables());
        }
        t.setSubject(subject);
        t.setBodyHtml(html.isBlank() ? null : html);
        t.setBodyText(text.isBlank() ? null : text);
        t.setCustomized(true);
        t.setUpdatedBy(access.current().getEmail());
        return templateView(templates.save(t));
    }

    @Transactional
    public Map<String, Object> resetTemplate(String code) {
        EmailTemplate t = templates.findByCode(code).orElseThrow(() -> new IllegalArgumentException("Template not found"));
        Default d = DEFAULTS.stream().filter(x -> x.code().equals(code)).findFirst().orElseThrow();
        t.setSubject(d.subject());
        t.setBodyHtml(d.html());
        t.setBodyText(d.text());
        t.setVariables(d.variables());
        t.setCustomized(false);
        t.setUpdatedBy(access.current().getEmail());
        return templateView(templates.save(t));
    }

    /** The template filled in with sample values (or the draft being edited, when given). */
    @Transactional(readOnly = true)
    public Map<String, Object> preview(String code, TemplateInput draft) {
        EmailTemplate t = templates.findByCode(code).orElseThrow(() -> new IllegalArgumentException("Template not found"));
        Map<String, String> vars = new HashMap<>(baseVars(settings()));
        vars.put("name", "Ava");
        vars.put("email", "ava@example.com");
        vars.put("resetLink", "https://example.com/reset-password?token=sample");
        vars.put("minutes", "30");
        String subject = draft != null && draft.subject() != null ? draft.subject() : t.getSubject();
        String html = draft != null && draft.bodyHtml() != null ? draft.bodyHtml() : t.getBodyHtml();
        String text = draft != null && draft.bodyText() != null ? draft.bodyText() : t.getBodyText();
        return Map.of("subject", fill(subject, vars, false), "html", fill(html, vars, true), "text", fill(text, vars, false));
    }

    Map<String, Object> templateView(EmailTemplate t) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("code", t.getCode());
        m.put("name", t.getName());
        m.put("description", t.getDescription());
        m.put("subject", t.getSubject());
        m.put("bodyHtml", t.getBodyHtml());
        m.put("bodyText", t.getBodyText());
        m.put("variables", t.getVariables() == null ? List.of() : Arrays.asList(t.getVariables().split(",")));
        m.put("customized", Boolean.TRUE.equals(t.getCustomized()));
        m.put("updatedBy", t.getUpdatedBy());
        m.put("updatedAt", t.getUpdatedAt());
        return m;
    }

    // ------------------------------------------------------------------ sending

    record Rendered(String subject, String html, String text) {
    }

    /** Queues an email from a template, from the default account. Returns false when email isn't set up. */
    public boolean send(String code, String to, Map<String, String> vars) {
        return send(code, to, vars, null);
    }

    /** Queues an email to someone at a studio: from the studio's own account, or the default. */
    public boolean send(String code, String to, Map<String, String> vars, Long salonId) {
        SmtpFields s = senderFor(salonId);
        if (!s.usable() || to == null || !EMAIL.matcher(to).matches()) return false;
        Map<String, String> all = new HashMap<>(baseVars(s));
        all.putAll(vars);
        Rendered r;
        try {
            r = render(code, all);
        } catch (RuntimeException e) {
            log.warn("Email {} not prepared: {}", code, e.getMessage());
            return false;
        }
        pool.submit(() -> {
            try {
                deliver(s, to, r);
                log.info("Email {} sent to {}", code, mask(to));
            } catch (Exception e) {
                log.warn("Email {} to {} failed: {}", code, mask(to), e.getMessage());
            }
        });
        return true;
    }

    Rendered render(String code, Map<String, String> vars) {
        EmailTemplate t = templates.findByCode(code).orElseThrow(() -> new IllegalStateException("Missing email template " + code));
        return new Rendered(fill(t.getSubject(), vars, false).replaceAll("[\\r\\n]+", " "),
                t.getBodyHtml() == null ? null : fill(t.getBodyHtml(), vars, true),
                t.getBodyText() == null ? null : fill(t.getBodyText(), vars, false));
    }

    void deliver(SmtpFields s, String to, Rendered r) throws Exception {
        deliver(s, to, r, null, null);
    }

    /**
     * Sends one marketing email now (on the caller's thread) through the studio's own account or the default.
     * Returns null when it was accepted by the mail server, otherwise a short reason.
     */
    public String sendNow(Long salonId, String to, String subject, String html, String text,
                          Map<String, String> headers, String fromName) {
        SmtpFields s = senderFor(salonId);
        if (!s.usable()) return "Email isn't set up";
        if (to == null || !EMAIL.matcher(to).matches()) return "No valid email address";
        try {
            deliver(s, to, new Rendered(subject.replaceAll("[\\r\\n]+", " "), html, text), headers, fromName);
            return null;
        } catch (Exception e) {
            log.warn("Marketing email to {} failed: {}", mask(to), e.getMessage());
            return friendly(e);
        }
    }

    /** Which account this studio's email goes out from: OWN, DEFAULT or NONE, and the from address. */
    @Transactional(readOnly = true)
    public Map<String, Object> senderSummary(Long salonId) {
        StudioEmailSettings own = salonId == null ? null : studioRepo.findById(salonId).orElse(null);
        Map<String, Object> m = new LinkedHashMap<>();
        if (own != null && own.usable()) {
            m.put("source", "OWN");
            m.put("fromAddress", own.getFromAddress());
        } else if (settings().usable()) {
            m.put("source", "DEFAULT");
            m.put("fromAddress", settings().getFromAddress());
        } else {
            m.put("source", "NONE");
        }
        m.put("ready", !"NONE".equals(m.get("source")));
        return m;
    }

    void deliver(SmtpFields s, String to, Rendered r, Map<String, String> headers, String fromName) throws Exception {
        Properties p = new Properties();
        int port = s.getPort() == null ? 587 : s.getPort();
        EmailSettings.Security sec = s.getSecurity() == null ? EmailSettings.Security.STARTTLS : s.getSecurity();
        String pw = box.decrypt(s.getPasswordEnc());
        boolean auth = notBlank(s.getUsername());
        p.put("mail.transport.protocol", sec == EmailSettings.Security.SSL ? "smtps" : "smtp");
        String prefix = sec == EmailSettings.Security.SSL ? "mail.smtps." : "mail.smtp.";
        p.put(prefix + "host", s.getHost());
        p.put(prefix + "port", String.valueOf(port));
        p.put(prefix + "auth", String.valueOf(auth));
        p.put(prefix + "connectiontimeout", "10000");
        p.put(prefix + "timeout", "15000");
        p.put(prefix + "writetimeout", "15000");
        if (sec == EmailSettings.Security.STARTTLS) {
            p.put("mail.smtp.starttls.enable", "true");
            p.put("mail.smtp.starttls.required", "true");
        }
        if (sec != EmailSettings.Security.NONE) p.put(prefix + "ssl.checkserveridentity", "true");
        Session session = Session.getInstance(p);
        MimeMessage msg = new MimeMessage(session);
        String name = notBlank(fromName) ? fromName : notBlank(s.getFromName()) ? s.getFromName() : "Vela Muse";
        msg.setFrom(new InternetAddress(s.getFromAddress(), name, "UTF-8"));
        if (headers != null) {
            for (Map.Entry<String, String> h : headers.entrySet()) msg.setHeader(h.getKey(), h.getValue());
        }
        if (notBlank(s.getReplyTo())) msg.setReplyTo(new InternetAddress[]{new InternetAddress(s.getReplyTo())});
        msg.setRecipient(Message.RecipientType.TO, new InternetAddress(to));
        msg.setSubject(r.subject(), "UTF-8");
        msg.setSentDate(new Date());
        if (r.html() != null && r.text() != null) {
            MimeMultipart alt = new MimeMultipart("alternative");
            MimeBodyPart text = new MimeBodyPart();
            text.setText(r.text(), "UTF-8");
            MimeBodyPart html = new MimeBodyPart();
            html.setContent(r.html(), "text/html; charset=UTF-8");
            alt.addBodyPart(text);
            alt.addBodyPart(html);
            msg.setContent(alt);
        } else if (r.html() != null) {
            msg.setContent(r.html(), "text/html; charset=UTF-8");
        } else {
            msg.setText(Objects.requireNonNullElse(r.text(), ""), StandardCharsets.UTF_8.name());
        }
        Transport transport = session.getTransport();
        try {
            if (auth) transport.connect(s.getHost(), port, s.getUsername(), pw);
            else transport.connect();
            transport.sendMessage(msg, msg.getAllRecipients());
        } finally {
            transport.close();
        }
    }

    // ------------------------------------------------------------------ helpers

    Map<String, String> baseVars(SmtpFields s) {
        Map<String, String> m = new HashMap<>();
        m.put("appName", notBlank(s.getFromName()) ? s.getFromName() : "Vela Muse");
        m.put("supportEmail", notBlank(s.getReplyTo()) ? s.getReplyTo() : Objects.requireNonNullElse(s.getFromAddress(), ""));
        return m;
    }

    static String fill(String template, Map<String, String> vars, boolean html) {
        if (template == null) return null;
        Matcher m = VAR.matcher(template);
        StringBuilder out = new StringBuilder();
        while (m.find()) {
            String v = vars.getOrDefault(m.group(1), "");
            m.appendReplacement(out, Matcher.quoteReplacement(html ? escape(v) : v));
        }
        m.appendTail(out);
        return out.toString();
    }

    static Set<String> varsIn(String s) {
        Set<String> out = new LinkedHashSet<>();
        Matcher m = VAR.matcher(s);
        while (m.find()) out.add(m.group(1));
        return out;
    }

    static String escape(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&#39;");
    }

    static String friendly(Exception e) {
        String msg = Objects.requireNonNullElse(e.getMessage(), e.getClass().getSimpleName());
        if (msg.contains("535") || msg.toLowerCase(Locale.ROOT).contains("authentication")) {
            return "the mail server rejected the username or password (for Gmail, use an app password).";
        }
        if (msg.toLowerCase(Locale.ROOT).contains("timed out") || msg.toLowerCase(Locale.ROOT).contains("connect")) {
            return "couldn't reach the mail server. Check the server name, port and security setting.";
        }
        return msg.length() > 200 ? msg.substring(0, 200) : msg;
    }

    static String mask(String email) {
        int at = email.indexOf('@');
        return at <= 1 ? "***" + email.substring(Math.max(at, 0)) : email.charAt(0) + "***" + email.substring(at);
    }

    private static boolean notBlank(String s) {
        return s != null && !s.isBlank();
    }
}
