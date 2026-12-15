package com.juaracoding;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.Map;
import java.util.Properties;

/**
 * Creates PostgreSQL JDBC connections using {@link Properties} loaded from
 * OS environment variables with fallback to a local {@code .env} file.
 */
public final class DatabaseConnection {

    private final String jdbcUrl;
    private final Properties connectionProperties;

    public DatabaseConnection(Properties envProperties) {
        String host = requireProperty(envProperties, "DB_HOST");
        String port = getOrDefault(envProperties, "DB_PORT", "5434");
        String dbName = requireProperty(envProperties, "DB_NAME");
        String user = requireProperty(envProperties, "DB_USER");
        String password = requireProperty(envProperties, "DB_PASSWORD");

        validatePort(port);

        this.jdbcUrl = String.format("jdbc:postgresql://%s:%s/%s", host, port, dbName);
        this.connectionProperties = new Properties();
        this.connectionProperties.setProperty("user", user);
        this.connectionProperties.setProperty("password", password);
    }

    /**
     * Loads configuration from {@code .env} (if present) merged with
     * {@link System#getenv()}.
     */
    public static DatabaseConnection fromEnv() throws IOException {
        return fromEnv(Paths.get(".env"), System.getenv());
    }

    static DatabaseConnection fromEnv(Path dotEnvPath, Map<String, String> osEnv) throws IOException {
        Properties merged = new Properties();
        if (Files.exists(dotEnvPath)) {
            try (Reader reader = Files.newBufferedReader(dotEnvPath, StandardCharsets.UTF_8)) {
                merged.load(reader);
            }
        }
        osEnv.forEach((key, value) -> {
            if (value != null) {
                merged.setProperty(key, value);
            }
        });
        return new DatabaseConnection(merged);
    }

    private static String getOrDefault(Properties props, String key, String defaultValue) {
        String value = props.getProperty(key);
        return (value == null || value.isBlank()) ? defaultValue : value.trim();
    }

    private static String requireProperty(Properties props, String key) {
        String value = props.getProperty(key);
        if (value == null || value.isBlank()) {
            throw new IllegalStateException(
                    "Missing required property: " + key
                            + ". Define it in your OS environment or .env file.");
        }
        return value.trim();
    }

    private static void validatePort(String port) {
        try {
            int parsed = Integer.parseInt(port);
            if (parsed < 1 || parsed > 65535) {
                throw new IllegalStateException("DB_PORT must be between 1 and 65535, got: " + port);
            }
        } catch (NumberFormatException ex) {
            throw new IllegalStateException("DB_PORT must be a valid integer, got: " + port, ex);
        }
    }

    public String getJdbcUrl() {
        return jdbcUrl;
    }

    public String getUser() {
        return connectionProperties.getProperty("user");
    }

    /**
     * Opens a new PostgreSQL JDBC connection using the configured properties.
     */
    public Connection openConnection() throws SQLException {
        return DriverManager.getConnection(jdbcUrl, connectionProperties);
    }
}
