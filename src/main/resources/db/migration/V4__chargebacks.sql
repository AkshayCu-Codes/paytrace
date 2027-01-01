ALTER TABLE ledger_entry
    DROP CONSTRAINT ledger_entry_type_check,
    ADD CONSTRAINT ledger_entry_type_check CHECK (type IN ('PAYMENT', 'REFUND', 'CHARGEBACK', 'PAYOUT'));
