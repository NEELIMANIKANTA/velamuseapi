package com.vela.mail;

import jakarta.persistence.EntityManagerFactory;
import org.hibernate.jpa.HibernatePersistenceConfiguration;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;

import static org.junit.jupiter.api.Assertions.assertTrue;

/** The email template bodies must be big text columns on MySQL (a small column stopped the app starting once). */
class EmailTemplateDdlTest {

    static String mysqlDdl(Class<?>... entities) throws Exception {
        Path out = Files.createTempFile("vela-ddl", ".sql");
        Files.delete(out);
        HibernatePersistenceConfiguration cfg = new HibernatePersistenceConfiguration("ddl-check");
        for (Class<?> c : entities) cfg.managedClass(c);
        EntityManagerFactory emf = cfg
                .property("hibernate.dialect", "org.hibernate.dialect.MySQLDialect")
                .property("jakarta.persistence.database-product-name", "MySQL")
                .property("jakarta.persistence.database-major-version", "8")
                .property("jakarta.persistence.database-minor-version", "0")
                .property("hibernate.boot.allow_jdbc_metadata_access", "false")
                .property("jakarta.persistence.schema-generation.scripts.action", "create")
                .property("jakarta.persistence.schema-generation.scripts.create-target", out.toString())
                .createEntityManagerFactory();
        emf.close();
        return Files.readString(out).toLowerCase(Locale.ROOT);
    }

    @Test
    void mysqlGetsMediumTextBodies() throws Exception {
        String ddl = mysqlDdl(EmailTemplate.class);
        assertTrue(ddl.contains("body_html mediumtext"), ddl);
        assertTrue(ddl.contains("body_text mediumtext"), ddl);
    }
}
