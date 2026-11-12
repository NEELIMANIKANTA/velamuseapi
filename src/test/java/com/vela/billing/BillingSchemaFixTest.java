package com.vela.billing;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Old databases have audience as ENUM('INDIVIDUAL','SCHOOL'); the fix must let CLIENT memberships in. */
class BillingSchemaFixTest {

    @Test
    void widensOldEnumAudienceColumns() {
        DriverManagerDataSource ds = new DriverManagerDataSource("jdbc:h2:mem:schemafix;MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", "");
        JdbcTemplate jdbc = new JdbcTemplate(ds);
        jdbc.execute("CREATE TABLE subscription_plan (id BIGINT PRIMARY KEY, audience ENUM('INDIVIDUAL','SCHOOL') NOT NULL)");
        jdbc.execute("CREATE TABLE subscription (id BIGINT PRIMARY KEY, audience ENUM('INDIVIDUAL','SCHOOL') NOT NULL)");
        jdbc.execute("INSERT INTO subscription_plan VALUES (1, 'SCHOOL')");

        new BillingSchemaFix(jdbc).widenAudienceColumns();
        new BillingSchemaFix(jdbc).widenAudienceColumns(); // running again is harmless

        jdbc.execute("INSERT INTO subscription_plan VALUES (2, 'CLIENT')");
        jdbc.execute("INSERT INTO subscription VALUES (1, 'CLIENT')");
        assertEquals("SCHOOL", jdbc.queryForObject("SELECT audience FROM subscription_plan WHERE id = 1", String.class));
        assertEquals(2, jdbc.queryForObject("SELECT COUNT(*) FROM subscription_plan", Integer.class));
    }
}
