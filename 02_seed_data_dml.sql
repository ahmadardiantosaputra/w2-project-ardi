-- ============================================================================
-- File        : 02_seed_data_dml.sql
-- Project     : Core Banking Fraud & Audit Trail - Database Testing
-- Bank        : Bank Digital JuaraCoding
-- Dialect     : PostgreSQL
-- Description : DML seeding script with QA edge-case test data:
--               - 5 customers (including mixed-case 'Aminah' & 'Hermawan')
--               - 6 savings accounts (boundary balances 1M & 20M, out-of-range, FROZEN)
--               - 8 transactions (SUCCESS, FAILED over limit, FAILED insufficient
--                 balance, multi-channel, TRX-2026 & TRX-2025 reference prefixes)
-- ============================================================================

BEGIN;

-- ----------------------------------------------------------------------------
-- 1. Seed Customers (5 records)
--    Varied letter cases in full_name validate case-insensitive ILIKE search.
-- ----------------------------------------------------------------------------
INSERT INTO customers (cif_number, full_name, nik, email, phone_number, kyc_status)
VALUES
    ('CIF-2026-0001', 'Siti aminah',          '3273014506920001', 'siti.aminah@juaracoding.id',     '+6281211110001', 'VERIFIED'),
    ('CIF-2026-0002', 'Budi HERMAWAN',        '3273011203880002', 'budi.hermawan@juaracoding.id',   '+6281211110002', 'VERIFIED'),
    ('CIF-2026-0003', 'Rina Kusuma',          '3174056208950003', 'rina.kusuma@juaracoding.id',     '+6281211110003', 'VERIFIED'),
    ('CIF-2026-0004', 'aminah Putri Lestari', '3578025401990004', 'aminah.putri@juaracoding.id',    '+6281211110004', 'VERIFIED'),
    ('CIF-2026-0005', 'Andi Pratama',         '3374010911900005', 'andi.pratama@juaracoding.id',    '+6281211110005', 'PENDING');

-- ----------------------------------------------------------------------------
-- 2. Seed Savings Accounts (6 records)
--    Covers exact BETWEEN boundaries (1,000,000 & 20,000,000), mid-range,
--    outside range (< 1M and > 20M), and non-ACTIVE (FROZEN) inside range.
-- ----------------------------------------------------------------------------
INSERT INTO accounts (customer_id, account_number, account_type, currency, balance, daily_limit, status)
VALUES
    ((SELECT customer_id FROM customers WHERE cif_number = 'CIF-2026-0001'), '8801000001', 'SAVINGS', 'IDR', 15000000.00, 25000000.00, 'ACTIVE'),
    ((SELECT customer_id FROM customers WHERE cif_number = 'CIF-2026-0002'), '8801000002', 'SAVINGS', 'IDR', 20000000.00, 25000000.00, 'ACTIVE'),
    ((SELECT customer_id FROM customers WHERE cif_number = 'CIF-2026-0003'), '8801000003', 'SAVINGS', 'IDR',  1000000.00, 10000000.00, 'ACTIVE'),
    ((SELECT customer_id FROM customers WHERE cif_number = 'CIF-2026-0004'), '8801000004', 'SAVINGS', 'IDR', 35000000.00, 50000000.00, 'ACTIVE'),
    ((SELECT customer_id FROM customers WHERE cif_number = 'CIF-2026-0005'), '8801000005', 'SAVINGS', 'IDR',   450000.00, 10000000.00, 'ACTIVE'),
    ((SELECT customer_id FROM customers WHERE cif_number = 'CIF-2026-0002'), '8801000006', 'SAVINGS', 'IDR', 12500000.00, 25000000.00, 'FROZEN');

-- ----------------------------------------------------------------------------
-- 3. Seed Transactions (8 records)
--    Covers:
--    - MOBILE_BANKING + SUCCESS
--    - INTERNET_BANKING / ATM + SUCCESS (proves channel filter in Query 2)
--    - MOBILE_BANKING + FAILED (proves status filter in Query 2)
--    - FAILED due to Over Limit (TRX-2026 prefix)
--    - FAILED due to Insufficient Balance (TRX-2026 and TRX-2025 prefixes)
--    - Distinct amounts for unambiguous TOP 2 ranking in Query 4
-- ----------------------------------------------------------------------------
INSERT INTO transactions (
    reference_number,
    source_account_id,
    destination_account_id,
    transaction_type,
    channel,
    amount,
    fee_amount,
    status,
    failure_reason,
    created_at
)
VALUES
    -- 1. Successful Mobile Banking transfer
    (
        'TRX-20260115-0001',
        (SELECT account_id FROM accounts WHERE account_number = '8801000001'),
        (SELECT account_id FROM accounts WHERE account_number = '8801000002'),
        'TRANSFER',
        'MOBILE_BANKING',
        2500000.00,
        2500.00,
        'SUCCESS',
        NULL,
        '2026-01-15 09:15:00+07'
    ),
    -- 2. Successful Mobile Banking transfer (large amount)
    (
        'TRX-20260116-0002',
        (SELECT account_id FROM accounts WHERE account_number = '8801000004'),
        (SELECT account_id FROM accounts WHERE account_number = '8801000001'),
        'TRANSFER',
        'MOBILE_BANKING',
        18000000.00,
        0.00,
        'SUCCESS',
        NULL,
        '2026-01-16 14:30:00+07'
    ),
    -- 3. Successful Internet Banking transfer (excluded by Query 2 channel filter)
    (
        'TRX-20260117-0003',
        (SELECT account_id FROM accounts WHERE account_number = '8801000002'),
        (SELECT account_id FROM accounts WHERE account_number = '8801000003'),
        'TRANSFER',
        'INTERNET_BANKING',
        5000000.00,
        2500.00,
        'SUCCESS',
        NULL,
        '2026-01-17 11:05:00+07'
    ),
    -- 4. Successful ATM transfer (excluded by Query 2 channel filter)
    (
        'TRX-20260118-0004',
        (SELECT account_id FROM accounts WHERE account_number = '8801000003'),
        (SELECT account_id FROM accounts WHERE account_number = '8801000005'),
        'TRANSFER',
        'ATM',
        750000.00,
        6500.00,
        'SUCCESS',
        NULL,
        '2026-01-18 16:45:00+07'
    ),
    -- 5. Failed Mobile Banking transfer: Over daily limit (highest nominal in table)
    (
        'TRX-20260119-0005',
        (SELECT account_id FROM accounts WHERE account_number = '8801000002'),
        (SELECT account_id FROM accounts WHERE account_number = '8801000004'),
        'TRANSFER',
        'MOBILE_BANKING',
        30000000.00,
        0.00,
        'FAILED',
        'Over daily transfer limit: requested Rp 30,000,000 exceeds Rp 25,000,000 limit',
        '2026-01-19 10:20:00+07'
    ),
    -- 6. Failed Mobile Banking transfer: Insufficient balance (TRX-2026 prefix)
    (
        'TRX-20260120-0006',
        (SELECT account_id FROM accounts WHERE account_number = '8801000005'),
        (SELECT account_id FROM accounts WHERE account_number = '8801000001'),
        'TRANSFER',
        'MOBILE_BANKING',
        1200000.00,
        2500.00,
        'FAILED',
        'Insufficient balance: available Rp 450,000 is less than total debit Rp 1,202,500',
        '2026-01-20 13:10:00+07'
    ),
    -- 7. Failed Internet Banking transfer: Over limit (TRX-2026 prefix)
    (
        'TRX-20260121-0007',
        (SELECT account_id FROM accounts WHERE account_number = '8801000003'),
        (SELECT account_id FROM accounts WHERE account_number = '8801000002'),
        'TRANSFER',
        'INTERNET_BANKING',
        15000000.00,
        2500.00,
        'FAILED',
        'Over daily transfer limit: requested Rp 15,000,000 exceeds Rp 10,000,000 limit',
        '2026-01-21 08:50:00+07'
    ),
    -- 8. Historical 2025 failed transfer (proves LIKE 'TRX-2026%' in Query 5 excludes 2025)
    (
        'TRX-20251229-0008',
        (SELECT account_id FROM accounts WHERE account_number = '8801000005'),
        (SELECT account_id FROM accounts WHERE account_number = '8801000003'),
        'TRANSFER',
        'MOBILE_BANKING',
        900000.00,
        2500.00,
        'FAILED',
        'Insufficient balance: historical 2025 failed transfer attempt',
        '2025-12-29 21:00:00+07'
    );

COMMIT;
