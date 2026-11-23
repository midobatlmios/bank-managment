INSERT INTO account_products (
    code,
    name,
    monthly_fee,
    annual_interest_rate,
    default_overdraft_limit,
    default_daily_transfer_limit,
    default_per_transfer_limit,
    max_accounts_per_user,
    active,
    created_at,
    updated_at
) VALUES
    ('CURRENT', 'Current Account', 20.00, 0.00, 1000.00, 5000.00, 2000.00, 1, TRUE, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6)),
    ('SAVINGS', 'Savings Account', 0.00, 2.00, 0.00, 5000.00, 2000.00, 1, TRUE, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6));

INSERT INTO ledger_accounts (
    account_number,
    system_code,
    kind,
    type,
    owner_user_id,
    owner_display_name,
    product_id,
    currency,
    balance,
    overdraft_limit,
    daily_transfer_limit,
    per_transfer_limit,
    status,
    opened_at,
    closed_at,
    version,
    created_at,
    updated_at
) VALUES
    (NULL, 'OWNER_EQUITY_MAD', 'SYSTEM', 'EQUITY', NULL, NULL, NULL, 'MAD', 0.00, 0.00, NULL, NULL, 'ACTIVE', UTC_TIMESTAMP(6), NULL, 0, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6)),
    (NULL, 'CASH_VAULT_MAD', 'SYSTEM', 'ASSET', NULL, NULL, NULL, 'MAD', 0.00, 0.00, NULL, NULL, 'ACTIVE', UTC_TIMESTAMP(6), NULL, 0, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6)),
    (NULL, 'FEE_INCOME_MAD', 'SYSTEM', 'INCOME', NULL, NULL, NULL, 'MAD', 0.00, 0.00, NULL, NULL, 'ACTIVE', UTC_TIMESTAMP(6), NULL, 0, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6)),
    (NULL, 'INTEREST_EXPENSE_MAD', 'SYSTEM', 'EXPENSE', NULL, NULL, NULL, 'MAD', 0.00, 0.00, NULL, NULL, 'ACTIVE', UTC_TIMESTAMP(6), NULL, 0, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6));

INSERT INTO journal_entries (
    reference,
    type,
    source,
    source_ref,
    currency,
    description,
    reverses_entry_id,
    created_by,
    created_at
) VALUES (
    '00000000-0000-0000-0000-000000000001',
    'OPENING_EQUITY',
    'SEED',
    'OPENING_EQUITY',
    'MAD',
    'Opening equity seed entry',
    NULL,
    NULL,
    UTC_TIMESTAMP(6)
);

INSERT INTO postings (
    entry_id,
    account_id,
    direction,
    amount,
    balance_after,
    created_at
) VALUES (
    (SELECT id FROM journal_entries WHERE source = 'SEED' AND source_ref = 'OPENING_EQUITY'),
    (SELECT id FROM ledger_accounts WHERE system_code = 'CASH_VAULT_MAD'),
    'DEBIT',
    10000000.00,
    NULL,
    UTC_TIMESTAMP(6)
), (
    (SELECT id FROM journal_entries WHERE source = 'SEED' AND source_ref = 'OPENING_EQUITY'),
    (SELECT id FROM ledger_accounts WHERE system_code = 'OWNER_EQUITY_MAD'),
    'CREDIT',
    10000000.00,
    NULL,
    UTC_TIMESTAMP(6)
);
