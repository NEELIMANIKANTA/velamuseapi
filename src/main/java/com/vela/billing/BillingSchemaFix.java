package com.vela.billing;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Locale;

/**
 * Older databases created the plan "audience" columns as ENUM('INDIVIDUAL','SCHOOL'), which rejects the newer
 * CLIENT memberships (schema updates never widen an existing column). Turns them into plain text once.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class BillingSchemaFix {

    private final JdbcTemplate jdbc;

    @EventListener(ApplicationReadyEvent.class)
    public void widenAudienceColumns() {
        for (String table : List.of("subscription_plan", "subscription")) {
            try {
                List<String> types = jdbc.queryForList(
                        "SELECT DATA_TYPE FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND UPPER(TABLE_NAME) = ? AND UPPER(COLUMN_NAME) = 'AUDIENCE'",
                        String.class, table.toUpperCase(Locale.ROOT));
                if (types.stream().noneMatch(t -> t != null && t.toLowerCase(Locale.ROOT).contains("enum"))) continue;
                jdbc.execute("ALTER TABLE " + table + " MODIFY COLUMN audience VARCHAR(12) NOT NULL");
                log.info("Widened {}.audience to text so client memberships can be saved", table);
            } catch (Exception e) {
                log.warn("Could not check or widen {}.audience: {}", table, e.getMessage());
            }
        }
    }
}
