-- ============================================================================
-- File        : 03_qa_validation_queries.sql
-- Project     : Core Banking Fraud & Audit Trail - Database Testing
-- Bank        : Bank Digital JuaraCoding
-- Dialect     : PostgreSQL
-- Description : QA validation & fraud/anomaly investigation queries:
--               - Part A: 5 Mandatory QA Validation Queries
--               - Part B: Bonus Fraud & Anomaly Audit Queries (Active)
--               - Part C: Bonus Negative-Test Constraint Proofs (Commented)
-- ============================================================================

-- ============================================================================
-- PART A: MANDATORY QA VALIDATION QUERIES
-- ============================================================================

-- ----------------------------------------------------------------------------
-- Query 1: Active accounts with balance between Rp 1,000,000 and Rp 20,000,000
--          sorted from highest balance to lowest (BETWEEN, ORDER BY).
-- Expected with seed data: 3 rows (8801000002, 8801000001, 8801000003).
-- Excludes 8801000004 (35M), 8801000005 (450K), and 8801000006 (FROZEN).
-- ----------------------------------------------------------------------------
SELECT
    account_id,
    customer_id,
    account_number,
    account_type,
    currency,
    balance,
    status
FROM accounts
WHERE status = 'ACTIVE'
  AND balance BETWEEN 1000000.00 AND 20000000.00
ORDER BY balance DESC;

-- ----------------------------------------------------------------------------
-- Query 2: Transactions via 'MOBILE_BANKING' channel with status 'SUCCESS'
--          (WHERE ... AND ...).
-- Expected with seed data: 2 rows (TRX-20260115-0001, TRX-20260116-0002).
-- ----------------------------------------------------------------------------
SELECT
    transaction_id,
    reference_number,
    source_account_id,
    destination_account_id,
    transaction_type,
    channel,
    amount,
    fee_amount,
    status,
    created_at
FROM transactions
WHERE channel = 'MOBILE_BANKING'
  AND status = 'SUCCESS'
ORDER BY created_at ASC;

-- ----------------------------------------------------------------------------
-- Query 3: Customers whose name contains 'Aminah' or 'Hermawan',
--          case-insensitive (ILIKE, OR).
-- Expected with seed data: 3 rows ('Siti aminah', 'Budi HERMAWAN',
-- 'aminah Putri Lestari').
-- ----------------------------------------------------------------------------
SELECT
    customer_id,
    cif_number,
    full_name,
    email,
    kyc_status
FROM customers
WHERE full_name ILIKE '%Aminah%'
   OR full_name ILIKE '%Hermawan%'
ORDER BY customer_id ASC;

-- ----------------------------------------------------------------------------
-- Query 4: Top 2 largest transfer transactions (ORDER BY ... DESC LIMIT 2).
-- Expected with seed data: TRX-20260119-0005 (30,000,000.00) and
-- TRX-20260116-0002 (18,000,000.00).
-- ----------------------------------------------------------------------------
SELECT
    transaction_id,
    reference_number,
    source_account_id,
    destination_account_id,
    channel,
    amount,
    status,
    created_at
FROM transactions
WHERE transaction_type = 'TRANSFER'
ORDER BY amount DESC
LIMIT 2;

-- ----------------------------------------------------------------------------
-- Query 5: Failed transactions and their failure reasons where reference
--          number starts with 'TRX-2026' (LIKE).
-- Expected with seed data: 3 rows (TRX-20260119-0005, TRX-20260120-0006,
-- TRX-20260121-0007). Excludes TRX-20251229-0008.
-- ----------------------------------------------------------------------------
SELECT
    transaction_id,
    reference_number,
    channel,
    amount,
    status,
    failure_reason,
    created_at
FROM transactions
WHERE status = 'FAILED'
  AND reference_number LIKE 'TRX-2026%'
ORDER BY created_at ASC;


-- ============================================================================
-- PART B: BONUS FRAUD & ANOMALY AUDIT QUERIES (ACTIVE)
-- ============================================================================

-- ----------------------------------------------------------------------------
-- Bonus Audit 1: Detect potential limit-bypass bug or fraud — any SUCCESS
--                transaction exceeding the source account's daily_limit, OR
--                executed from a non-ACTIVE (FROZEN/CLOSED) account.
-- Expected with clean data: 0 rows (proves no limit-bypass or frozen-account leak).
-- ----------------------------------------------------------------------------
SELECT
    t.transaction_id,
    t.reference_number,
    a.account_number        AS source_account_number,
    a.status                AS source_account_status,
    a.daily_limit,
    t.amount                AS transfer_amount,
    t.status                AS transaction_status
FROM transactions t
JOIN accounts a ON a.account_id = t.source_account_id
WHERE t.status = 'SUCCESS'
  AND (t.amount > a.daily_limit OR a.status <> 'ACTIVE');

-- ----------------------------------------------------------------------------
-- Bonus Audit 2: Channel & status summary for QA reconciliation report.
-- ----------------------------------------------------------------------------
SELECT
    channel,
    status,
    COUNT(*)                AS total_transactions,
    SUM(amount)             AS total_amount,
    SUM(fee_amount)         AS total_fees
FROM transactions
GROUP BY channel, status
ORDER BY channel ASC, status ASC;


-- ============================================================================
-- PART C: BONUS NEGATIVE-TEST CONSTRAINT PROOFS (COMMENTED OUT)
-- Uncomment any block below individually to prove that database-level
-- constraints block anomalous data even if frontend/API validation is bypassed.
-- ============================================================================

/*
-- Negative Test 1: Attempt to insert negative account balance
-- Expected Error: violates check constraint "chk_accounts_balance_non_negative"
INSERT INTO accounts (customer_id, account_number, balance)
VALUES (1, '8801999991', -50000.00);

-- Negative Test 2: Attempt zero or negative transfer amount
-- Expected Error: violates check constraint "chk_transactions_amount_positive"
INSERT INTO transactions (
    reference_number, source_account_id, destination_account_id,
    channel, amount, status
)
VALUES ('TRX-20269999-NEG1', 1, 2, 'MOBILE_BANKING', 0.00, 'SUCCESS');

-- Negative Test 3: Attempt self-transfer (same source and destination account)
-- Expected Error: violates check constraint "chk_transactions_distinct_accounts"
INSERT INTO transactions (
    reference_number, source_account_id, destination_account_id,
    channel, amount, status
)
VALUES ('TRX-20269999-NEG2', 1, 1, 'MOBILE_BANKING', 100000.00, 'SUCCESS');

-- Negative Test 4: Attempt FAILED transaction without failure_reason
-- Expected Error: violates check constraint "chk_transactions_failure_reason_consistency"
INSERT INTO transactions (
    reference_number, source_account_id, destination_account_id,
    channel, amount, status, failure_reason
)
VALUES ('TRX-20269999-NEG3', 1, 2, 'MOBILE_BANKING', 100000.00, 'FAILED', NULL);

-- Negative Test 5: Attempt invalid NIK format (less than 16 digits)
-- Expected Error: violates check constraint "chk_customers_nik_digits"
INSERT INTO customers (cif_number, full_name, nik, email, phone_number)
VALUES ('CIF-2026-9999', 'Anomaly User', '12345', 'anomaly@juaracoding.id', '+6281200009999');
*/
