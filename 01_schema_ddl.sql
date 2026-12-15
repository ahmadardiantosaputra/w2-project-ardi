-- ============================================================================
-- File        : 01_schema_ddl.sql
-- Project     : Core Banking Fraud & Audit Trail - Database Testing
-- Bank        : Bank Digital JuaraCoding
-- Dialect     : PostgreSQL
-- Description : DDL script creating customers, accounts, and transactions
--               tables with banking-grade NUMERIC precision and integrity
--               constraints (PRIMARY KEY, UNIQUE, NOT NULL, CHECK, FOREIGN KEY).
-- ============================================================================

-- Idempotent reset: drop dependent tables first in reverse dependency order
DROP TABLE IF EXISTS transactions CASCADE;
DROP TABLE IF EXISTS accounts CASCADE;
DROP TABLE IF EXISTS customers CASCADE;

-- ----------------------------------------------------------------------------
-- 1. Table: customers
--    Stores master customer profile & KYC identity data.
-- ----------------------------------------------------------------------------
CREATE TABLE customers (
    customer_id     BIGSERIAL       PRIMARY KEY,
    cif_number      VARCHAR(20)     NOT NULL UNIQUE,
    full_name       VARCHAR(120)    NOT NULL,
    nik             CHAR(16)        NOT NULL UNIQUE,
    email           VARCHAR(150)    NOT NULL UNIQUE,
    phone_number    VARCHAR(20)     NOT NULL,
    kyc_status      VARCHAR(20)     NOT NULL DEFAULT 'VERIFIED',
    created_at      TIMESTAMPTZ     NOT NULL DEFAULT CURRENT_TIMESTAMP,

    CONSTRAINT chk_customers_nik_digits
        CHECK (nik ~ '^[0-9]{16}$'),
    CONSTRAINT chk_customers_kyc_status
        CHECK (kyc_status IN ('PENDING', 'VERIFIED', 'REJECTED'))
);

-- ----------------------------------------------------------------------------
-- 2. Table: accounts
--    Stores customer bank accounts with exact NUMERIC(15,2) balance precision.
-- ----------------------------------------------------------------------------
CREATE TABLE accounts (
    account_id      BIGSERIAL       PRIMARY KEY,
    customer_id     BIGINT          NOT NULL,
    account_number  VARCHAR(20)     NOT NULL UNIQUE,
    account_type    VARCHAR(20)     NOT NULL DEFAULT 'SAVINGS',
    currency        CHAR(3)         NOT NULL DEFAULT 'IDR',
    balance         NUMERIC(15, 2)  NOT NULL DEFAULT 0.00,
    daily_limit     NUMERIC(15, 2)  NOT NULL DEFAULT 25000000.00,
    status          VARCHAR(20)     NOT NULL DEFAULT 'ACTIVE',
    opened_at       TIMESTAMPTZ     NOT NULL DEFAULT CURRENT_TIMESTAMP,

    CONSTRAINT fk_accounts_customer
        FOREIGN KEY (customer_id) REFERENCES customers (customer_id)
        ON UPDATE CASCADE
        ON DELETE RESTRICT,
    CONSTRAINT chk_accounts_type
        CHECK (account_type IN ('SAVINGS', 'CHECKING', 'TIME_DEPOSIT')),
    CONSTRAINT chk_accounts_currency
        CHECK (currency IN ('IDR', 'USD', 'SGD')),
    CONSTRAINT chk_accounts_balance_non_negative
        CHECK (balance >= 0.00),
    CONSTRAINT chk_accounts_daily_limit_positive
        CHECK (daily_limit > 0.00),
    CONSTRAINT chk_accounts_status
        CHECK (status IN ('ACTIVE', 'FROZEN', 'CLOSED'))
);

-- ----------------------------------------------------------------------------
-- 3. Table: transactions
--    Immutable audit trail of transfer attempts (success, pending, failed).
-- ----------------------------------------------------------------------------
CREATE TABLE transactions (
    transaction_id          BIGSERIAL       PRIMARY KEY,
    reference_number        VARCHAR(40)     NOT NULL UNIQUE,
    source_account_id       BIGINT          NOT NULL,
    destination_account_id  BIGINT          NOT NULL,
    transaction_type        VARCHAR(20)     NOT NULL DEFAULT 'TRANSFER',
    channel                 VARCHAR(30)     NOT NULL,
    amount                  NUMERIC(15, 2)  NOT NULL,
    fee_amount              NUMERIC(15, 2)  NOT NULL DEFAULT 0.00,
    status                  VARCHAR(20)     NOT NULL,
    failure_reason          VARCHAR(255)    NULL,
    created_at              TIMESTAMPTZ     NOT NULL DEFAULT CURRENT_TIMESTAMP,

    CONSTRAINT fk_transactions_source_account
        FOREIGN KEY (source_account_id) REFERENCES accounts (account_id)
        ON UPDATE CASCADE
        ON DELETE RESTRICT,
    CONSTRAINT fk_transactions_dest_account
        FOREIGN KEY (destination_account_id) REFERENCES accounts (account_id)
        ON UPDATE CASCADE
        ON DELETE RESTRICT,
    CONSTRAINT chk_transactions_distinct_accounts
        CHECK (source_account_id <> destination_account_id),
    CONSTRAINT chk_transactions_type
        CHECK (transaction_type IN ('TRANSFER', 'PAYMENT', 'TOPUP')),
    CONSTRAINT chk_transactions_channel
        CHECK (channel IN ('MOBILE_BANKING', 'INTERNET_BANKING', 'ATM', 'TELLER', 'API')),
    CONSTRAINT chk_transactions_amount_positive
        CHECK (amount > 0.00),
    CONSTRAINT chk_transactions_fee_non_negative
        CHECK (fee_amount >= 0.00),
    CONSTRAINT chk_transactions_status
        CHECK (status IN ('SUCCESS', 'FAILED', 'PENDING')),
    CONSTRAINT chk_transactions_failure_reason_consistency
        CHECK (
            (status = 'FAILED' AND failure_reason IS NOT NULL AND LENGTH(TRIM(failure_reason)) > 0)
            OR (status <> 'FAILED' AND failure_reason IS NULL)
        )
);

-- Helpful indexes for QA audit & fraud investigation queries
CREATE INDEX idx_accounts_status_balance ON accounts (status, balance DESC);
CREATE INDEX idx_transactions_channel_status ON transactions (channel, status);
CREATE INDEX idx_transactions_amount_desc ON transactions (amount DESC);
CREATE INDEX idx_transactions_created_at ON transactions (created_at);
