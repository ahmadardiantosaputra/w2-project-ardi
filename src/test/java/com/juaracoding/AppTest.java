package com.juaracoding;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.Properties;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * Unit tests for {@link DatabaseConnection} and {@link DatabaseAutomationRunner}.
 */
public class AppTest {

    @Test
    public void testLoadPropertiesFromDotEnvWithOsOverride() throws Exception {
        Path tempEnv = Files.createTempFile("test-env-", ".env");
        try {
            Files.writeString(tempEnv,
                    "# Local settings\n"
                            + "DB_HOST=127.0.0.1\n"
                            + "DB_PORT=5433\n"
                            + "DB_NAME=juaracoding_bank\n"
                            + "DB_USER=qa_user\n"
                            + "DB_PASSWORD=p@ss=word==123\n",
                    StandardCharsets.UTF_8);

            DatabaseConnection db = DatabaseConnection.fromEnv(
                    tempEnv,
                    Map.of("DB_HOST", "prod-db.internal")
            );

            assertEquals("jdbc:postgresql://prod-db.internal:5433/juaracoding_bank", db.getJdbcUrl());
            assertEquals("qa_user", db.getUser());
        } finally {
            Files.deleteIfExists(tempEnv);
        }
    }

    @Test
    public void testDatabaseConnectionBuildsJdbcUrlWithDefaultPort() {
        Properties props = new Properties();
        props.setProperty("DB_HOST", "localhost");
        props.setProperty("DB_NAME", "juaracoding_bank");
        props.setProperty("DB_USER", "postgres");
        props.setProperty("DB_PASSWORD", "secret");

        DatabaseConnection db = new DatabaseConnection(props);
        assertEquals("jdbc:postgresql://localhost:5434/juaracoding_bank", db.getJdbcUrl());
        assertEquals("postgres", db.getUser());
    }

    @Test
    public void testDatabaseConnectionRejectsMissingRequiredProperty() {
        Properties props = new Properties();
        props.setProperty("DB_HOST", "localhost");

        try {
            new DatabaseConnection(props);
            fail("Expected IllegalStateException for missing DB_NAME");
        } catch (IllegalStateException ex) {
            assertTrue(ex.getMessage().contains("DB_NAME"));
        }
    }

    @Test
    public void testDatabaseConnectionRejectsInvalidPort() {
        Properties props = new Properties();
        props.setProperty("DB_HOST", "localhost");
        props.setProperty("DB_PORT", "abc");
        props.setProperty("DB_NAME", "juaracoding_bank");
        props.setProperty("DB_USER", "postgres");
        props.setProperty("DB_PASSWORD", "secret");

        try {
            new DatabaseConnection(props);
            fail("Expected IllegalStateException for invalid DB_PORT");
        } catch (IllegalStateException ex) {
            assertTrue(ex.getMessage().contains("DB_PORT"));
        }
    }

    @Test
    public void testConstraintViolationMatcher() {
        assertTrue(DatabaseAutomationRunner.isConstraintViolation("23514", "23514"));
        assertTrue(DatabaseAutomationRunner.isConstraintViolation("23505", "23505"));
        assertTrue(DatabaseAutomationRunner.isConstraintViolation("23503", "23514"));
        assertFalse(DatabaseAutomationRunner.isConstraintViolation("42P01", "23514"));
        assertFalse(DatabaseAutomationRunner.isConstraintViolation(null, "23514"));
    }

    @Test
    public void testTableAndSqlExceptionFormatting() {
        String table = DatabaseAutomationRunner.formatTable(
                List.of("account_number", "balance"),
                List.of(
                        List.of("8801000002", "20000000.00"),
                        List.of("8801000003", "1000000.00")
                ));
        assertTrue(table.contains("account_number | balance"));
        assertTrue(table.contains("8801000002     | 20000000.00"));
        assertTrue(table.contains("(2 row(s))"));

        SQLException ex = new SQLException("violates check constraint\n  \"chk_balance\"", "23514");
        assertEquals("SQLState=23514 | violates check constraint \"chk_balance\"",
                DatabaseAutomationRunner.formatSqlException(ex));
    }
}
