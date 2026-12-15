# VELA MUSE – Deploy checklist

For the release that adds: secrets in `secrets.properties`, role rules, UTC time, e-signatures,
licenses + student supervision, Hair Journey and Salon Analytics.

Work top to bottom. Steps marked **⚠** are the ones that break things if skipped.

---

## 0. Before you start (one-time decisions)

- [x] **Application ID = `com.velamuse.app`** (Android `namespace` + `applicationId`, iOS / macOS bundle ID,
      Linux app ID). It can never change after the first store upload. Use this exact ID for the
      Google Sign-In clients, the Maps key restriction and the Play / App Store listings.
- [ ] Decide the release version, e.g. `1.1.0+2` (`version:` in `vela/pubspec.yaml`).

## 1. Accounts and keys (Google Cloud, before building)

- [ ] **⚠ New Gemini API key.** Google disabled the old one as leaked; Clarity AI does not work until
      this is done. Create it in Google AI Studio and keep it for step 3. (Optional: an OpenAI key.)
- [ ] **Restrict the Maps API key** (Cloud Console → Credentials): Android apps (package name + release
      SHA-1) and iOS bundle ID; APIs: only Geocoding / Static Maps / Places that the app uses.
      The old key was in source code, so creating a new restricted key is better than restricting the old one.
- [ ] **⚠ Google Sign-In clients**, all in ONE Cloud project: **project 162499737534**.
      Its Web client `162499737534-gqrdto29tvjs9jb2qmtcnk6sgel7bhlq.apps.googleusercontent.com` is in
      `app_config.dart` (`googleClientId`) and in the backend's `google.oauth.client-ids`.
  - [x] Web client created. [x] Android client for `com.velamuse.app` created (same project).
  - [ ] Consent screen in this project (Google Auth Platform → Branding / Audience): app name, support email,
        External. Audience → **Test users**: add the Google accounts used for testing (app starts in Testing
        mode); **Publish app** before launch (only name/email/profile are requested, so no Google review).
  - Android / iOS client IDs are never put in code; Google matches them by package + SHA-1 / bundle ID.
    The client **secret** is not used anywhere: never put it in the app or backend.
  - The extra project "VELA MUSE Web" (204511732564) is not used and can be deleted.
  - [ ] **⚠ Android OAuth client SHA-1s** for package `com.velamuse.app` (open the Android client to add more).
        Add these SHA-1 fingerprints to it:
    - [ ] debug key (for `flutter run` on the dev PC): `B4:6B:ED:0E:5F:AA:4A:C3:AB:BD:30:06:2E:EB:86:F9:CD:02:9A:CC`
    - [ ] release / upload key (after creating it in step 6): `keytool -list -v -keystore <upload.jks>`
    - [ ] Play App Signing key (Play Console → App integrity, after the first upload)
  - [ ] You can delete the old Android client for `com.example.vela` once the new one works.
  - [ ] iOS OAuth client; add its `GIDClientID` and reversed-client-ID URL scheme to `ios/Runner/Info.plist`
        (not configured yet).
  - The backend verifies ID tokens issued for the Web client ID (default). If you add more, set
    `GOOGLE_OAUTH_CLIENT_IDS=id1,id2` in `secrets.properties`.

## 2. Database (MySQL server) – see DATABASE_SETUP.md for details

- [ ] **⚠ Backup first:** `mysqldump -u root -p --single-transaction vela_muse > vela_muse_$(date +%F).sql`
- [ ] Create the `vela_app` user (DATABASE_SETUP.md §1); stop using root.
- [ ] Change the **root password** (the old one was stored in plain text).
- [ ] Turn on SSL if `have_ssl` = YES (§2).
- [ ] **⚠ Firewall:** port 3306 open only to the app server's IP (§3).

## 3. Backend server: secrets

Create `secrets.properties` **next to the .war / in the folder you start it from** (or the same names as
environment variables; if you deploy the .war into an external Tomcat, use environment variables):

```properties
DB_URL=jdbc:mysql://160.250.204.215:3306/vela_muse?sslMode=REQUIRED&serverTimezone=UTC
DB_USERNAME=vela_app
DB_PASSWORD=<new password>
JWT_SECRET=<new random 64+ characters>      # changing it logs everyone out once
SEAWEEDFS_S3_ACCESS_KEY=<rotated key>
SEAWEEDFS_S3_SECRET_KEY=<rotated secret>
GEMINI_API_KEY=<new key from step 1>
OPENAI_API_KEY=
```

- [ ] Generate the JWT secret: `openssl rand -base64 64`
- [ ] Rotate the SeaweedFS keys (they were in source code).
- [ ] `chmod 600 secrets.properties`; it must never be committed (already in `.gitignore`).

## 4. Backend: build and deploy

- [ ] `cd velamuse && ./mvnw clean package` (tests now use an in-memory database, never the live one).
- [ ] Keep the **previous .war** for rollback.
- [ ] Deploy the new `target/velamuse-0.0.1-SNAPSHOT.war` and start it.
- [ ] Log shows `Started VelamuseApplication` and no `APPLICATION FAILED`.
      On first start Hibernate adds the new tables/columns (consultations, signatures, amendments,
      supervision, licenses, salon time zone, AI settings). That is expected.
- [ ] `curl https://api.velamuse.com/actuator/health` → `{"status":"UP"}`
- [ ] `curl https://api.velamuse.com/actuator/env` → **401/403** (must not be public).

## 5. Right after the first start

- [ ] **⚠ Run the one-time time-zone SQL** (DATABASE_SETUP.md §4) to shift old rows from India time to UTC.
      Run it once only.
- [ ] Log in as admin → **AI Engine settings** → it should say the key comes from the server →
      **Test connection** succeeds.
- [ ] Admin → **Studios**: set each salon's **time zone** (default is Eastern).
- [ ] Check there is at least one real admin account. (Public sign-up can no longer create admins;
      promote one in the database if needed:
      `UPDATE user_roles SET role='ROLE_ADMIN' WHERE user_id=<id>;`.)
- [ ] School records (attendance, hours, roadmap): the four `school_*` tables are created on start.
      Each school's existing **School Director** and **Instructor** roles get the new
      "Confirm attendance and hours" permission once; if a school removes it later, it stays removed.
      Ask each school director to open **Attendance & hours → School rules** and set their state's
      required hours (default 1500) before students start clocking in.
- [ ] Growth features (portfolios, client search, announcements, imports): the tables `salon_features`,
      `pro_profile`, `portfolio_item` and `business_message` are created on start, plus a `portfolios`
      column on the platform switches (empty means on). Every business starts with all its switches on.
      Existing **Manager** and **Instructor** roles get the new "Send announcements and reminders"
      permission once. The "Announcement or reminder" email template is added automatically.
      Portfolio share links use the web address set for billing (`/p/<link>`), so check it is the real
      site address. Announcements to clients go to the app only (no email) until marketing is decided.
- [ ] Marketing (campaigns and automatic messages by app, email, text and WhatsApp): the tables
      `message_provider`, `marketing_campaign`, `marketing_recipient`, `marketing_optout`,
      `marketing_automation` and `marketing_automation_log` are created on start, plus `marketing` columns
      on the platform and business switches (empty means on) and five client columns on `users`
      (`email_offers`, `whatsapp_offers`, `whatsapp_consent_at`, `whatsapp_consent_phone`, `birthday_md`).
      Existing **School Director** roles get "Run marketing" once; plain managers have it by default.
  - **`VELA_SECRETS_KEY` must be set** (32 bytes, base64) before anyone saves email, text or WhatsApp keys:
    they are stored encrypted with it, and changing it later makes the saved keys unreadable.
  - Sending keys are entered in the app, never in files: the Vela Muse default email on the admin
    **Email settings** page, the default text/WhatsApp keys on the admin marketing page, and each business's
    own keys under **Marketing → Sending setup**. A business without its own keys uses the default.
  - Unsubscribe links and the email open check use the web address set for billing
    (`<web>/u/<link>` and `<web>/api/v1/public/marketing/...`), so it must be the real site address and
    nginx must pass `/api/` through (it already does).
  - Do **not** set `vela.providers.allow-local` or the `vela.providers.*-base` / `vela.marketing.*-hour`
    settings on the live server; they exist only for the local test server.
  - Texts and WhatsApp go out 9 AM–8 PM in each business's time zone; automatic messages 10 AM–6 PM.
  - US rules: texts need A2P 10DLC registration in Twilio, WhatsApp marketing needs a Meta-approved template,
    and each business should add its postal address (it is printed at the bottom of marketing emails).

## 6. Mobile app: build

- [ ] `version:` bumped in `pubspec.yaml` (step 0).
- [ ] `dart_defines.json` (copy of `dart_defines.example.json`) with the **new restricted** Maps key;
      `android/local.properties` has `MAPS_API_KEY=<same key>`.
- [ ] **⚠ Release signing:** create an upload keystore and `android/key.properties`, and switch
      `buildTypes.release.signingConfig` away from the debug key.
- [ ] **⚠ Build against production:**
      ```
      flutter build appbundle --release --dart-define=ENV=prod --dart-define-from-file=dart_defines.json
      flutter build ipa       --release --dart-define=ENV=prod --dart-define-from-file=dart_defines.json
      ```
- [ ] `flutter analyze` → no issues; `flutter test` → only `auth_integration_test` needs a live backend.

## 7. Smoke test on real phones (prod backend)

| Role | Check |
|---|---|
| Client | Sign up (email) · Google sign-in · Hair Journey loads · signed record opens |
| Stylist | Profile → enter license (shows "Waiting for manager") · cannot sign until verified |
| Manager | Users → license icon → verify stylist · Analytics loads · cannot create admins |
| Stylist (verified) | Full consultation: photo-consent prompt → AI analysis → screen 09 signatures → locked |
| Student | Consult → AI step asks for approval · stylist approves in hub · supervisor signs |
| Admin | App versions edit works · audit log shows LICENSE_VERIFIED and sign-ins |

- [ ] Times show in local US time (audit log, signed time), dates as MM/DD/YYYY.

## 8. Release and retire old app versions

- [ ] Publish to Play / App Store.
- [ ] **⚠ Once the new version is live in both stores:** Admin → App versions → set
      `minSupportedVersion` to the new version with force update on, for ANDROID and IOS.
      Old versions cannot sign in with Google (no ID token), still carry the leaked keys,
      and keep consultations only on the phone.

## Rollback

1. Stop the backend, redeploy the previous .war.
2. If data looks wrong, restore the step-2 backup:
   `mysql -u root -p vela_muse < vela_muse_<date>.sql` (new tables are ignored by the old version).
3. The JWT secret change cannot be rolled back for users; they just log in again.

## Known gaps (not blocking this release)

- Signed consultations now have a client summary (print / save as PDF, email, texted secure link,
  30 days). Emailing it needs email set up (admin Email settings) and texting needs the Twilio settings;
  without them staff see a clear message and can still copy the link. The links use the web address
  in billing settings, so set it to the live web address before sending real links.
- Service catalog, bookings and reviews still live only on the phone.
- Audit logs are admin-only (no salon-scoped view for managers yet).
- Have a lawyer review the e-signature and photo-consent wording before launch.
