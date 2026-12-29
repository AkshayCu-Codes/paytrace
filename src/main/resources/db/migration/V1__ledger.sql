CREATE TABLE ledger_entry (
    event_id      UUID PRIMARY KEY,              -- makes redelivered events harmless
    merchant_id   TEXT        NOT NULL,
    type          TEXT        NOT NULL CHECK (type IN ('PAYMENT', 'REFUND', 'PAYOUT')),
    amount_cents  BIGINT      NOT NULL CHECK (amount_cents > 0),
    fee_cents     BIGINT      NOT NULL CHECK (fee_cents >= 0),
    currency      CHAR(3)     NOT NULL,
    business_date DATE        NOT NULL,
    recorded_at   TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX ledger_report_idx ON ledger_entry (merchant_id, business_date);
