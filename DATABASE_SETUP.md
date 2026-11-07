# Database hardening (MySQL on 160.250.204.215)

The app reads its connection from `secrets.properties` (or environment variables):

| Key | Default in application.properties |
|---|---|
| `DB_URL` | current server URL, SSL off |
| `DB_USERNAME` | `root` |
| `DB_PASSWORD` | none: must be set |

Nothing changes until you set these. Do the steps below on the database server, then switch.

## 1. Create a dedicated app user (instead of root)

Run as root in the MySQL shell. Replace the password and, ideally, `%` with your app server's IP.

```sql
CREATE USER 'vela_app'@'%' IDENTIFIED BY 'choose-a-long-random-password';
-- ddl-auto=update needs CREATE/ALTER/INDEX/REFERENCES; drop those once the schema is stable.
GRANT SELECT, INSERT, UPDATE, DELETE, CREATE, ALTER, INDEX, REFERENCES
  ON vela_muse.* TO 'vela_app'@'%';
FLUSH PRIVILEGES;
```

Then in `secrets.properties`:

```properties
DB_USERNAME=vela_app
DB_PASSWORD=choose-a-long-random-password
```

## 2. Turn on SSL

MySQL 8 creates SSL certificates automatically. Check with:

```sql
SHOW VARIABLES LIKE 'have_ssl';   -- should be YES
```

If it says YES, switch the URL in `secrets.properties`:

```properties
DB_URL=jdbc:mysql://160.250.204.215:3306/vela_muse?sslMode=REQUIRED&serverTimezone=UTC
```

`allowPublicKeyRetrieval=true` is no longer needed once SSL is on. Optionally force SSL for the app user:

```sql
ALTER USER 'vela_app'@'%' REQUIRE SSL;
```

## 3. Close port 3306 to the internet

Allow 3306 only from the app server's IP (cloud firewall / security group, or `ufw allow from <app-ip> to any port 3306`).
Then change the root password, because the old one was stored in plain text.

## 4. One-time: convert existing timestamps from India time to UTC

Before this change the server stored timestamps as India time (IST, UTC+5:30). It now stores UTC.
Rows written before the switch are 5 h 30 min ahead. Run this **once**, right after deploying the
UTC version and before much new data arrives (take a backup first):

```sql
UPDATE audit_logs           SET created_at    = created_at    - INTERVAL 330 MINUTE;
UPDATE users                SET created_at    = created_at    - INTERVAL 330 MINUTE;
UPDATE salons               SET created_at    = created_at    - INTERVAL 330 MINUTE;
UPDATE stored_files         SET created_at    = created_at    - INTERVAL 330 MINUTE;
UPDATE app_version_configs  SET updated_at    = updated_at    - INTERVAL 330 MINUTE;
UPDATE user_devices         SET created_at    = created_at    - INTERVAL 330 MINUTE,
                                updated_at    = updated_at    - INTERVAL 330 MINUTE,
                                last_login_at = last_login_at - INTERVAL 330 MINUTE;
```

Limit each statement with `WHERE <column> < '<deploy time in UTC>'` if new rows were already written.
The consultation, chair and AI tables are new and already UTC.
