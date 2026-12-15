package com.juaracoding;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.sql.Connection;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;

/**
 * Entry point for running PostgreSQL QA automation tests (positive & negative)
 * against the existing database and writing the report to {@code qa_automation_report.txt}.
 */
public class App {

    static final Path REPORT_PATH = Paths.get("qa_automation_report.txt");

    public static void main(String[] args) {
        String targetUrl = "(uninitialized)";
        try {
            DatabaseConnection db = DatabaseConnection.fromEnv();
            targetUrl = db.getJdbcUrl();
            System.out.println("Connecting to PostgreSQL: " + targetUrl + " (user=" + db.getUser() + ")");

            DatabaseAutomationRunner runner = new DatabaseAutomationRunner();
            try (Connection connection = db.openConnection()) {
                boolean allPassed = runner.runAllAndWriteReport(connection, REPORT_PATH, targetUrl);
                String reportContent = Files.readString(REPORT_PATH, StandardCharsets.UTF_8);
                System.out.println(reportContent);
                System.out.println("Report saved to: " + REPORT_PATH.toAbsolutePath());

                if (!allPassed) {
                    System.err.println("One or more database automation tests FAILED.");
                    System.exit(1);
                }
            }
        } catch (Exception ex) {
            writeFailureReport(targetUrl, ex);
            System.err.println("Database automation failed: " + ex.getMessage());
            System.err.println("Failure report saved to: " + REPORT_PATH.toAbsolutePath());
            System.exit(1);
        }
    }

    private static void writeFailureReport(String targetUrl, Exception ex) {
        String timestamp = ZonedDateTime.now().format(DateTimeFormatter.ISO_OFFSET_DATE_TIME);
        String content = String.format(
                "================================================================================%n"
                        + "BANK DIGITAL JUARACODING - CORE BANKING DATABASE AUTOMATION TEST REPORT%n"
                        + "================================================================================%n"
                        + "Timestamp : %s%n"
                        + "Target DB : %s%n"
                        + "Overall   : ERROR%n"
                        + "Message   : %s%n"
                        + "================================================================================%n",
                timestamp, targetUrl, ex.getMessage());
        try {
            Files.writeString(REPORT_PATH, content, StandardCharsets.UTF_8);
        } catch (IOException ioEx) {
            System.err.println("Also failed to write report file: " + ioEx.getMessage());
        }
    }
}
