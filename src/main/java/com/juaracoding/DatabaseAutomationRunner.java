package com.juaracoding;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Savepoint;
import java.sql.Statement;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Runs positive QA validation queries and negative constraint integrity tests
 * against PostgreSQL without resetting existing schema/seed data, and builds
 * a human-readable text report.
 */
public final class DatabaseAutomationRunner {

    private static final BigDecimal ONE_MILLION = new BigDecimal("1000000.00");
    private static final BigDecimal TWENTY_MILLION = new BigDecimal("20000000.00");

    private final List<TestResult> results = new ArrayList<>();
    private final StringBuilder reportBody = new StringBuilder();

    /**
     * Represents the outcome of a single positive or negative database test case.
     */
    public record TestResult(String id, String category, String name, boolean passed, String detail) {
    }

    @FunctionalInterface
    private interface ResultSetValidator {
        void validate(List<List<String>> rows, List<String> headers) throws AssertionError;
    }

    /**
     * Executes all positive and negative test cases on the given connection and
     * writes the full report to {@code reportPath}.
     *
     * @return {@code true} if every test case passed
     */
    public boolean runAllAndWriteReport(Connection connection, Path reportPath, String jdbcUrl) throws IOException {
        results.clear();
        reportBody.setLength(0);

        boolean originalAutoCommit = true;
        try {
            originalAutoCommit = connection.getAutoCommit();
            runPositiveTests(connection);
            runNegativeTests(connection);
        } catch (SQLException ex) {
            results.add(new TestResult(
                    "SYS-00", "SYSTEM", "Unexpected SQL execution error", false,
                    formatSqlException(ex)));
        } finally {
            try {
                connection.setAutoCommit(originalAutoCommit);
            } catch (SQLException ignored) {
                // Best-effort restore
            }
        }

        String fullReport = buildReportText(jdbcUrl);
        Files.writeString(reportPath, fullReport, StandardCharsets.UTF_8);
        return results.stream().allMatch(TestResult::passed);
    }

    private void runPositiveTests(Connection connection) {
        verifyConnectionAndTables(connection);

        runQueryTest(
                connection,
                "PT-02",
                "Query 1: Active accounts with balance BETWEEN 1,000,000 AND 20,000,000 (DESC)",
                """
                SELECT account_id, customer_id, account_number, account_type, currency, balance, status
                FROM accounts
                WHERE status = 'ACTIVE'
                  AND balance BETWEEN 1000000.00 AND 20000000.00
                ORDER BY balance DESC
                """,
                (rows, headers) -> {
                    assertTrue(!rows.isEmpty(), "Expected at least 1 active account in balance range");
                    BigDecimal previousBalance = null;
                    for (List<String> row : rows) {
                        BigDecimal balance = new BigDecimal(row.get(5));
                        String status = row.get(6);
                        assertTrue("ACTIVE".equals(status), "Expected ACTIVE status, got: " + status);
                        assertTrue(
                                balance.compareTo(ONE_MILLION) >= 0 && balance.compareTo(TWENTY_MILLION) <= 0,
                                "Balance out of BETWEEN range: " + balance);
                        if (previousBalance != null) {
                            assertTrue(previousBalance.compareTo(balance) >= 0,
                                    "Balances not ordered DESC: " + previousBalance + " < " + balance);
                        }
                        previousBalance = balance;
                    }
                });

        runQueryTest(
                connection,
                "PT-03",
                "Query 2: Transactions via MOBILE_BANKING with status SUCCESS",
                """
                SELECT transaction_id, reference_number, source_account_id, destination_account_id,
                       transaction_type, channel, amount, fee_amount, status, created_at
                FROM transactions
                WHERE channel = 'MOBILE_BANKING'
                  AND status = 'SUCCESS'
                ORDER BY created_at ASC
                """,
                (rows, headers) -> {
                    assertTrue(!rows.isEmpty(), "Expected at least 1 MOBILE_BANKING SUCCESS transaction");
                    for (List<String> row : rows) {
                        assertTrue("MOBILE_BANKING".equals(row.get(5)), "Unexpected channel: " + row.get(5));
                        assertTrue("SUCCESS".equals(row.get(8)), "Unexpected status: " + row.get(8));
                    }
                });

        runQueryTest(
                connection,
                "PT-04",
                "Query 3: Customers matching 'Aminah' or 'Hermawan' (case-insensitive ILIKE)",
                """
                SELECT customer_id, cif_number, full_name, email, kyc_status
                FROM customers
                WHERE full_name ILIKE '%Aminah%'
                   OR full_name ILIKE '%Hermawan%'
                ORDER BY customer_id ASC
                """,
                (rows, headers) -> {
                    assertTrue(!rows.isEmpty(), "Expected at least 1 customer matching Aminah/Hermawan");
                    for (List<String> row : rows) {
                        String lower = row.get(2).toLowerCase(Locale.ROOT);
                        assertTrue(lower.contains("aminah") || lower.contains("hermawan"),
                                "Name does not match ILIKE filter: " + row.get(2));
                    }
                });

        runQueryTest(
                connection,
                "PT-05",
                "Query 4: Top 2 largest TRANSFER transactions (ORDER BY amount DESC LIMIT 2)",
                """
                SELECT transaction_id, reference_number, source_account_id, destination_account_id,
                       channel, amount, status, created_at
                FROM transactions
                WHERE transaction_type = 'TRANSFER'
                ORDER BY amount DESC
                LIMIT 2
                """,
                (rows, headers) -> {
                    assertTrue(!rows.isEmpty() && rows.size() <= 2,
                            "Expected 1 to 2 rows, got: " + rows.size());
                    BigDecimal previous = null;
                    for (List<String> row : rows) {
                        BigDecimal amount = new BigDecimal(row.get(5));
                        if (previous != null) {
                            assertTrue(previous.compareTo(amount) >= 0,
                                    "Amounts not ordered DESC: " + previous + " < " + amount);
                        }
                        previous = amount;
                    }
                });

        runQueryTest(
                connection,
                "PT-06",
                "Query 5: Failed transactions with reference_number LIKE 'TRX-2026%'",
                """
                SELECT transaction_id, reference_number, channel, amount, status, failure_reason, created_at
                FROM transactions
                WHERE status = 'FAILED'
                  AND reference_number LIKE 'TRX-2026%'
                ORDER BY created_at ASC
                """,
                (rows, headers) -> {
                    assertTrue(!rows.isEmpty(), "Expected at least 1 FAILED transaction starting with TRX-2026");
                    for (List<String> row : rows) {
                        String ref = row.get(1);
                        String status = row.get(4);
                        String reason = row.get(5);
                        assertTrue(ref.startsWith("TRX-2026"), "Reference does not start with TRX-2026: " + ref);
                        assertTrue("FAILED".equals(status), "Expected FAILED status, got: " + status);
                        assertTrue(reason != null && !reason.isBlank() && !"NULL".equals(reason),
                                "Missing failure_reason for failed transaction: " + ref);
                    }
                });

        runQueryTest(
                connection,
                "PT-07",
                "Audit Bonus 1: No SUCCESS transaction exceeds daily_limit or uses non-ACTIVE account",
                """
                SELECT t.transaction_id, t.reference_number, a.account_number AS source_account_number,
                       a.status AS source_account_status, a.daily_limit, t.amount AS transfer_amount,
                       t.status AS transaction_status
                FROM transactions t
                JOIN accounts a ON a.account_id = t.source_account_id
                WHERE t.status = 'SUCCESS'
                  AND (t.amount > a.daily_limit OR a.status <> 'ACTIVE')
                """,
                (rows, headers) -> assertTrue(rows.isEmpty(),
                        "Detected " + rows.size() + " anomalous SUCCESS transaction(s)"));

        runQueryTest(
                connection,
                "PT-08",
                "Audit Bonus 2: Channel & status reconciliation summary",
                """
                SELECT channel, status, COUNT(*) AS total_transactions,
                       SUM(amount) AS total_amount, SUM(fee_amount) AS total_fees
                FROM transactions
                GROUP BY channel, status
                ORDER BY channel ASC, status ASC
                """,
                (rows, headers) -> assertTrue(!rows.isEmpty(), "Expected non-empty reconciliation summary"));
    }

    private void verifyConnectionAndTables(Connection connection) {
        final String id = "PT-01";
        final String name = "Database connectivity & non-empty core banking tables";
        try (Statement stmt = connection.createStatement();
             ResultSet rs = stmt.executeQuery(
                     "SELECT (SELECT COUNT(*) FROM customers) AS customers_count, "
                             + "(SELECT COUNT(*) FROM accounts) AS accounts_count, "
                             + "(SELECT COUNT(*) FROM transactions) AS transactions_count")) {
            List<String> headers = List.of("customers_count", "accounts_count", "transactions_count");
            List<List<String>> rows = readRows(rs, 3);
            long customersCount = Long.parseLong(rows.get(0).get(0));
            long accountsCount = Long.parseLong(rows.get(0).get(1));
            long transactionsCount = Long.parseLong(rows.get(0).get(2));

            assertTrue(customersCount >= 4, "Expected >= 4 customers, got: " + customersCount);
            assertTrue(accountsCount >= 4, "Expected >= 4 accounts, got: " + accountsCount);
            assertTrue(transactionsCount >= 6, "Expected >= 6 transactions, got: " + transactionsCount);

            recordPositiveSection(id, name, headers, rows, true,
                    String.format("customers=%d, accounts=%d, transactions=%d",
                            customersCount, accountsCount, transactionsCount));
        } catch (Exception | AssertionError ex) {
            recordPositiveSection(id, name, List.of(), List.of(), false, ex.getMessage());
        }
    }

    private void runQueryTest(
            Connection connection,
            String id,
            String name,
            String sql,
            ResultSetValidator validator) {
        try (Statement stmt = connection.createStatement();
             ResultSet rs = stmt.executeQuery(sql)) {
            ResultSetMetaData meta = rs.getMetaData();
            int colCount = meta.getColumnCount();
            List<String> headers = new ArrayList<>(colCount);
            for (int c = 1; c <= colCount; c++) {
                headers.add(meta.getColumnLabel(c));
            }
            List<List<String>> rows = readRows(rs, colCount);
            validator.validate(rows, headers);
            recordPositiveSection(id, name, headers, rows, true, rows.size() + " row(s) validated");
        } catch (Exception | AssertionError ex) {
            recordPositiveSection(id, name, List.of(), List.of(), false, ex.getMessage());
        }
    }

    private void runNegativeTests(Connection connection) throws SQLException {
        long existingCustomerId = fetchSingleLong(connection,
                "SELECT customer_id FROM customers ORDER BY customer_id ASC LIMIT 1",
                "No customer found for negative tests");
        List<Long> twoAccountIds = fetchTwoDistinctAccountIds(connection);
        String existingReference = fetchSingleString(connection,
                "SELECT reference_number FROM transactions ORDER BY transaction_id ASC LIMIT 1",
                "No transaction found for duplicate reference_number test");

        long srcAccountId = twoAccountIds.get(0);
        long dstAccountId = twoAccountIds.get(1);

        boolean prevAutoCommit = connection.getAutoCommit();
        connection.setAutoCommit(false);
        try {
            reportBody.append(System.lineSeparator())
                    .append("--------------------------------------------------------------------------------")
                    .append(System.lineSeparator())
                    .append("NEGATIVE TESTS (Constraint Integrity Verification via Rollback/Savepoint)")
                    .append(System.lineSeparator())
                    .append("--------------------------------------------------------------------------------")
                    .append(System.lineSeparator());

            executeNegativeTest(
                    connection,
                    "NT-01",
                    "Reject negative account balance (balance = -50000.00)",
                    "23514",
                    "INSERT INTO accounts (customer_id, account_number, balance) VALUES (?, '8899000001', -50000.00)",
                    ps -> ps.setLong(1, existingCustomerId));

            executeNegativeTest(
                    connection,
                    "NT-02",
                    "Reject zero transfer amount (amount = 0.00)",
                    "23514",
                    "INSERT INTO transactions (reference_number, source_account_id, destination_account_id, channel, amount, status) "
                            + "VALUES ('TRX-20269999-NT02', ?, ?, 'MOBILE_BANKING', 0.00, 'SUCCESS')",
                    ps -> {
                        ps.setLong(1, srcAccountId);
                        ps.setLong(2, dstAccountId);
                    });

            executeNegativeTest(
                    connection,
                    "NT-03",
                    "Reject self-transfer (source_account_id = destination_account_id)",
                    "23514",
                    "INSERT INTO transactions (reference_number, source_account_id, destination_account_id, channel, amount, status) "
                            + "VALUES ('TRX-20269999-NT03', ?, ?, 'MOBILE_BANKING', 100000.00, 'SUCCESS')",
                    ps -> {
                        ps.setLong(1, srcAccountId);
                        ps.setLong(2, srcAccountId);
                    });

            executeNegativeTest(
                    connection,
                    "NT-04",
                    "Reject FAILED transaction with NULL failure_reason",
                    "23514",
                    "INSERT INTO transactions (reference_number, source_account_id, destination_account_id, channel, amount, status, failure_reason) "
                            + "VALUES ('TRX-20269999-NT04', ?, ?, 'MOBILE_BANKING', 100000.00, 'FAILED', NULL)",
                    ps -> {
                        ps.setLong(1, srcAccountId);
                        ps.setLong(2, dstAccountId);
                    });

            executeNegativeTest(
                    connection,
                    "NT-05",
                    "Reject invalid NIK format (less than 16 digits)",
                    "23514",
                    "INSERT INTO customers (cif_number, full_name, nik, email, phone_number) "
                            + "VALUES ('CIF-2026-9995', 'Anomaly User', '12345', 'anomaly.nt05@juaracoding.id', '+6281200009995')",
                    ps -> {
                    });

            executeNegativeTest(
                    connection,
                    "NT-06",
                    "Reject duplicate transaction reference_number (UNIQUE constraint)",
                    "23505",
                    "INSERT INTO transactions (reference_number, source_account_id, destination_account_id, channel, amount, status) "
                            + "VALUES (?, ?, ?, 'MOBILE_BANKING', 50000.00, 'SUCCESS')",
                    ps -> {
                        ps.setString(1, existingReference);
                        ps.setLong(2, srcAccountId);
                        ps.setLong(3, dstAccountId);
                    });

            executeNegativeTest(
                    connection,
                    "NT-07",
                    "Reject non-existent customer_id foreign key on accounts",
                    "23503",
                    "INSERT INTO accounts (customer_id, account_number, balance) VALUES (-999999, '8899000007', 100000.00)",
                    ps -> {
                    });
        } finally {
            connection.rollback();
            connection.setAutoCommit(prevAutoCommit);
        }
    }

    @FunctionalInterface
    private interface StatementBinder {
        void bind(PreparedStatement ps) throws SQLException;
    }

    private void executeNegativeTest(
            Connection connection,
            String id,
            String name,
            String expectedSqlState,
            String sql,
            StatementBinder binder) throws SQLException {
        Savepoint savepoint = connection.setSavepoint(id);
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            binder.bind(ps);
            ps.executeUpdate();

            // Unexpected success: constraint did not block anomalous data
            connection.rollback(savepoint);
            String detail = "Expected SQLState " + expectedSqlState + " but INSERT succeeded without error";
            results.add(new TestResult(id, "NEGATIVE", name, false, detail));
            appendNegativeDetail(id, name, false, detail);
        } catch (SQLException ex) {
            connection.rollback(savepoint);
            String actualState = ex.getSQLState();
            boolean passed = isConstraintViolation(actualState, expectedSqlState);
            String detail = formatSqlException(ex);
            results.add(new TestResult(id, "NEGATIVE", name, passed, detail));
            appendNegativeDetail(id, name, passed, detail);
        }
    }

    static boolean isConstraintViolation(String actualSqlState, String expectedSqlState) {
        if (actualSqlState == null) {
            return false;
        }
        return expectedSqlState.equals(actualSqlState) || actualSqlState.startsWith("23");
    }

    static String formatSqlException(SQLException ex) {
        String message = ex.getMessage() == null ? "" : ex.getMessage().replaceAll("\\s+", " ").trim();
        return "SQLState=" + ex.getSQLState() + " | " + message;
    }

    private void recordPositiveSection(
            String id,
            String name,
            List<String> headers,
            List<List<String>> rows,
            boolean passed,
            String detail) {
        results.add(new TestResult(id, "POSITIVE", name, passed, detail));
        reportBody.append(System.lineSeparator())
                .append("[").append(passed ? "PASS" : "FAIL").append("] ")
                .append(id).append(" - ").append(name).append(System.lineSeparator())
                .append("Detail: ").append(detail).append(System.lineSeparator());
        if (!headers.isEmpty()) {
            reportBody.append(formatTable(headers, rows));
        }
    }

    private void appendNegativeDetail(String id, String name, boolean passed, String detail) {
        reportBody.append("[").append(passed ? "PASS" : "FAIL").append("] ")
                .append(id).append(" - ").append(name).append(System.lineSeparator())
                .append("  -> ").append(detail).append(System.lineSeparator());
    }

    private String buildReportText(String jdbcUrl) {
        long passedCount = results.stream().filter(TestResult::passed).count();
        long failedCount = results.size() - passedCount;
        String timestamp = ZonedDateTime.now().format(DateTimeFormatter.ISO_OFFSET_DATE_TIME);

        StringBuilder sb = new StringBuilder();
        sb.append("================================================================================").append(System.lineSeparator());
        sb.append("BANK DIGITAL JUARACODING - CORE BANKING DATABASE AUTOMATION TEST REPORT").append(System.lineSeparator());
        sb.append("================================================================================").append(System.lineSeparator());
        sb.append("Timestamp : ").append(timestamp).append(System.lineSeparator());
        sb.append("Target DB : ").append(jdbcUrl).append(System.lineSeparator());
        sb.append("Summary   : Total=").append(results.size())
                .append(", PASSED=").append(passedCount)
                .append(", FAILED=").append(failedCount).append(System.lineSeparator());
        sb.append("Overall   : ").append(failedCount == 0 ? "PASS" : "FAIL").append(System.lineSeparator());
        sb.append("================================================================================").append(System.lineSeparator());
        sb.append("TEST SUMMARY").append(System.lineSeparator());
        sb.append("--------------------------------------------------------------------------------").append(System.lineSeparator());
        for (TestResult result : results) {
            sb.append(String.format("[%s] %-6s %-8s %s (%s)%n",
                    result.passed() ? "PASS" : "FAIL",
                    result.id(),
                    result.category(),
                    result.name(),
                    result.detail()));
        }
        sb.append("--------------------------------------------------------------------------------").append(System.lineSeparator());
        sb.append("POSITIVE TESTS (QA Validation & Audit Queries)").append(System.lineSeparator());
        sb.append("--------------------------------------------------------------------------------");
        sb.append(reportBody);
        return sb.toString();
    }

    static String formatTable(List<String> headers, List<List<String>> rows) {
        int colCount = headers.size();
        int[] widths = new int[colCount];
        for (int c = 0; c < colCount; c++) {
            widths[c] = headers.get(c).length();
        }
        for (List<String> row : rows) {
            for (int c = 0; c < colCount; c++) {
                int cellLen = row.get(c).length();
                if (cellLen > widths[c]) {
                    widths[c] = cellLen;
                }
            }
        }

        StringBuilder sb = new StringBuilder();
        appendFormattedRow(sb, headers, widths);
        appendSeparator(sb, widths);
        for (List<String> row : rows) {
            appendFormattedRow(sb, row, widths);
        }
        sb.append("(").append(rows.size()).append(" row(s))").append(System.lineSeparator());
        return sb.toString();
    }

    private static void appendFormattedRow(StringBuilder sb, List<String> cols, int[] widths) {
        for (int i = 0; i < cols.size(); i++) {
            if (i > 0) {
                sb.append(" | ");
            }
            sb.append(String.format("%-" + widths[i] + "s", cols.get(i)));
        }
        sb.append(System.lineSeparator());
    }

    private static void appendSeparator(StringBuilder sb, int[] widths) {
        for (int i = 0; i < widths.length; i++) {
            if (i > 0) {
                sb.append("-+-");
            }
            sb.append("-".repeat(widths[i]));
        }
        sb.append(System.lineSeparator());
    }

    private static List<List<String>> readRows(ResultSet rs, int colCount) throws SQLException {
        List<List<String>> rows = new ArrayList<>();
        while (rs.next()) {
            List<String> row = new ArrayList<>(colCount);
            for (int c = 1; c <= colCount; c++) {
                String value = rs.getString(c);
                row.add(value == null ? "NULL" : value);
            }
            rows.add(row);
        }
        return rows;
    }

    private static long fetchSingleLong(Connection connection, String sql, String emptyMessage) throws SQLException {
        try (Statement stmt = connection.createStatement();
             ResultSet rs = stmt.executeQuery(sql)) {
            if (!rs.next()) {
                throw new SQLException(emptyMessage);
            }
            return rs.getLong(1);
        }
    }

    private static String fetchSingleString(Connection connection, String sql, String emptyMessage) throws SQLException {
        try (Statement stmt = connection.createStatement();
             ResultSet rs = stmt.executeQuery(sql)) {
            if (!rs.next()) {
                throw new SQLException(emptyMessage);
            }
            return rs.getString(1);
        }
    }

    private static List<Long> fetchTwoDistinctAccountIds(Connection connection) throws SQLException {
        List<Long> ids = new ArrayList<>(2);
        try (Statement stmt = connection.createStatement();
             ResultSet rs = stmt.executeQuery("SELECT account_id FROM accounts ORDER BY account_id ASC LIMIT 2")) {
            while (rs.next()) {
                ids.add(rs.getLong(1));
            }
        }
        if (ids.size() < 2) {
            throw new SQLException("Expected at least 2 accounts in database for negative tests");
        }
        return ids;
    }

    private static void assertTrue(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }

    public List<TestResult> getResults() {
        return List.copyOf(results);
    }
}
