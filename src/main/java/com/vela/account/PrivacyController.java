package com.vela.account;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.util.HtmlUtils;

/**
 * Public privacy policy page (the app stores need a web address for it; the app opens it too).
 * Company name, contact email and date come from settings. Have it reviewed by counsel before release.
 */
@RestController
public class PrivacyController {

    private final String company;
    private final String contactEmail;
    private final String updated;

    public PrivacyController(@Value("${vela.privacy.company-name:VELA MUSE}") String company,
                             @Value("${vela.privacy.contact-email:}") String contactEmail,
                             @Value("${vela.privacy.last-updated:November 9, 2026}") String updated) {
        this.company = HtmlUtils.htmlEscape(company);
        this.contactEmail = contactEmail == null ? "" : HtmlUtils.htmlEscape(contactEmail.trim());
        this.updated = HtmlUtils.htmlEscape(updated);
    }

    @GetMapping(value = "/api/v1/public/privacy", produces = MediaType.TEXT_HTML_VALUE)
    public ResponseEntity<String> privacy() {
        String contact = contactEmail.isEmpty()
                ? "through the salon where you book, or from the app (Profile &rsaquo; Privacy &amp; data)"
                : "at <a href=\"mailto:" + contactEmail + "\">" + contactEmail + "</a> or from the app (Profile &rsaquo; Privacy &amp; data)";
        String html = """
                <!doctype html><html lang="en"><head><meta charset="utf-8">
                <meta name="viewport" content="width=device-width, initial-scale=1">
                <title>Privacy Policy · %1$s</title>
                <style>
                  :root{color-scheme:light dark;--bg:#F7F3ED;--fg:#17130F;--muted:#5F574F;--accent:#7B5626;--line:#E4DCD1}
                  @media (prefers-color-scheme:dark){:root{--bg:#14100D;--fg:#F3ECE3;--muted:#B8AC9E;--accent:#DDB47A;--line:#3A3029}}
                  body{margin:0;background:var(--bg);color:var(--fg);font:16px/1.6 -apple-system,Segoe UI,Roboto,Helvetica,Arial,sans-serif}
                  main{max-width:760px;margin:0 auto;padding:32px 20px 64px}
                  h1{font-size:30px;margin:0 0 4px} h2{font-size:19px;margin:32px 0 8px;color:var(--accent)}
                  p,li{color:var(--fg)} .muted{color:var(--muted)} a{color:var(--accent)}
                  table{border-collapse:collapse;width:100%%;font-size:15px} td,th{border:1px solid var(--line);padding:8px;text-align:left;vertical-align:top}
                </style></head><body><main>
                <h1>Privacy Policy</h1>
                <p class="muted">%1$s · Last updated %2$s</p>
                <p>This policy explains what the %1$s app collects, why, who it is shared with, and the choices you have.
                It applies to clients, students, stylists and salon staff in the United States.</p>

                <h2>What we collect</h2>
                <table>
                <tr><th>Information</th><th>Why</th></tr>
                <tr><td>Name, email, phone, sign-in method (email or Google), profile photo</td><td>Your account, booking and contacting you about visits</td></tr>
                <tr><td>Bookings, waitlist spots, reviews and ratings</td><td>Running appointments; showing service ratings (reviews show first name and last initial)</td></tr>
                <tr><td>Consultation records: hair history, goals, allergies and sensitivities you mention, photos, the agreed plan and your e-signature</td><td>Planning a safe service and keeping a record of what you agreed to</td></tr>
                <tr><td>For staff and students: license details, leave requests, lessons, practice videos and grades</td><td>Salon operations and training</td></tr>
                <tr><td>Device name and model, sign-in times</td><td>Showing your signed-in devices and keeping accounts secure</td></tr>
                <tr><td>Your location, only when you allow it</td><td>Showing the nearest salon. It is used for that search and not stored.</td></tr>
                </table>

                <h2>AI analysis of photos</h2>
                <p>A stylist may use AI to help analyze a consultation. Photos are sent to the AI provider only if you agree
                on the consent screen; otherwise the analysis uses only your answers and the stylist's notes.
                We do not use photos for face recognition or face measurements, and we do not create biometric identifiers.</p>

                <h2>Text messages</h2>
                <p>We text you only if you turn it on in the app (Profile &rsaquo; Text messages). There are two separate choices:
                appointment reminders and waitlist openings, and rebooking reminders and offers. Message frequency varies.
                Message and data rates may apply. Reply STOP to any message to stop, or HELP for help.
                Consent to texts is not a condition of any purchase. We record when you agreed and for which number.</p>

                <h2>Who we share it with</h2>
                <ul>
                <li>The salon where you book or work, and its staff, to provide the service.</li>
                <li>Service providers who run parts of the app for us under contract: hosting and storage, the AI provider
                (photos only with your consent), and our text message provider.</li>
                <li>Authorities when the law requires it.</li>
                </ul>
                <p><strong>We do not sell your personal information and we do not share it for cross-context behavioral advertising.</strong></p>

                <h2>How long we keep it</h2>
                <p>We keep your information while you have an account. When you delete your account we remove your profile,
                reviews, waitlist spots, messages, devices, unsigned consultation drafts, leave requests and practice videos.
                The salon keeps signed consultation records (your record of an agreed hair or chemical service) for legal and
                safety reasons, and past bookings without your name or phone number for its business records.
                Security logs are kept to protect the service.</p>

                <h2>Your choices and rights</h2>
                <ul>
                <li><strong>See or download your data:</strong> Profile &rsaquo; Privacy &amp; data &rsaquo; Download my data.</li>
                <li><strong>Delete your account:</strong> Profile &rsaquo; Privacy &amp; data &rsaquo; Delete my account.</li>
                <li><strong>Correct your data:</strong> edit your profile, or ask your salon.</li>
                <li><strong>Stop texts:</strong> reply STOP or turn texts off in the app.</li>
                </ul>
                <p>California residents have the right to know, delete and correct personal information, to opt out of sale or
                sharing (we do neither), and to limit the use of sensitive personal information (we use it only to provide the
                service). We will not treat you differently for using these rights. You may use an authorized agent; we may ask
                you to confirm the request from your account. Residents of other states with privacy laws have similar rights
                and can use the same tools. You can also contact us %3$s.</p>

                <h2>Children</h2>
                <p>The app is not meant for children under 13, and we do not knowingly collect their information.</p>

                <h2>Security</h2>
                <p>Data is sent over encrypted connections, access is limited by role and salon, and sensitive actions are logged.
                No system is perfectly secure; tell us if you think your account was misused.</p>

                <h2>Changes</h2>
                <p>We will update this page and the date above when this policy changes, and tell you in the app about important changes.</p>

                <h2>Contact</h2>
                <p>Questions or requests: contact us %3$s.</p>
                </main></body></html>
                """.formatted(company, updated, contact);
        return ResponseEntity.ok().contentType(MediaType.TEXT_HTML).body(html);
    }
}
