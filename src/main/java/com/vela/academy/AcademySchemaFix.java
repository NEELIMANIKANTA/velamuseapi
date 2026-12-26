package com.vela.academy;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Locale;

/**
 * Schema updates never widen or relax an existing column, so older databases need two one-time fixes:
 * <ul>
 *   <li>academy_videos.kind was created as ENUM('LESSON','PRACTICE'); lesson files and practice photos need more kinds.</li>
 *   <li>academy_lessons.video_id and academy_practice.video_id were NOT NULL; a lesson can now be files only, and
 *       practice can be photos only.</li>
 * </ul>
 * Each check reads this app's own database only (TABLE_SCHEMA = DATABASE()): a copy of the database on the same
 * server has the same tables, and reading its columns would make the fix skip the real one.
 */
@Slf4j
@Component
@RequiredArgsConstructor
@Order(Ordered.HIGHEST_PRECEDENCE)
public class AcademySchemaFix {

    private final JdbcTemplate jdbc;

    @EventListener(ApplicationReadyEvent.class)
    public void fix() {
        try {
            if (columnType("academy_videos", "kind").contains("enum")) {
                jdbc.execute("ALTER TABLE academy_videos MODIFY COLUMN kind VARCHAR(12) NOT NULL");
                log.info("Widened academy_videos.kind to text so lesson files and practice photos can be saved");
            }
        } catch (Exception e) {
            log.warn("Could not check or widen academy_videos.kind: {}", e.getMessage());
        }
        for (String table : List.of("academy_lessons", "academy_practice")) {
            try {
                if ("NO".equalsIgnoreCase(nullable(table, "video_id"))) {
                    jdbc.execute("ALTER TABLE " + table + " MODIFY COLUMN video_id VARCHAR(36) NULL");
                    log.info("Made {}.video_id optional", table);
                }
            } catch (Exception e) {
                log.warn("Could not relax {}.video_id: {}", table, e.getMessage());
            }
        }
    }

    private String columnType(String table, String column) {
        List<String> t = jdbc.queryForList(
                "SELECT DATA_TYPE FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND UPPER(TABLE_NAME) = ? AND UPPER(COLUMN_NAME) = ?",
                String.class, table.toUpperCase(Locale.ROOT), column.toUpperCase(Locale.ROOT));
        return t.isEmpty() || t.get(0) == null ? "" : t.get(0).toLowerCase(Locale.ROOT);
    }

    private String nullable(String table, String column) {
        List<String> t = jdbc.queryForList(
                "SELECT IS_NULLABLE FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND UPPER(TABLE_NAME) = ? AND UPPER(COLUMN_NAME) = ?",
                String.class, table.toUpperCase(Locale.ROOT), column.toUpperCase(Locale.ROOT));
        return t.isEmpty() ? "" : String.valueOf(t.get(0));
    }
}
