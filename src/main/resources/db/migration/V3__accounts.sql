CREATE TABLE account (
    id            TEXT PRIMARY KEY,
    email         TEXT UNIQUE,                    -- empty for a visitor trying the sample
    password_hash TEXT,
    created_at    TIMESTAMPTZ NOT NULL DEFAULT now(),
    CHECK ((email IS NULL) = (password_hash IS NULL))
);

-- Records made before accounts existed have no owner who could sign in to see or delete them.
DELETE FROM ledger_entry;
ALTER TABLE ledger_entry ADD FOREIGN KEY (merchant_id) REFERENCES account (id) ON DELETE CASCADE;

CREATE TABLE usage_limit (
    key        TEXT        NOT NULL,
    expires_at TIMESTAMPTZ NOT NULL,
    used       INT         NOT NULL,
    PRIMARY KEY (key, expires_at)
);

-- The tables Spring Session expects.
CREATE TABLE spring_session (
    primary_id            CHAR(36) PRIMARY KEY,
    session_id            CHAR(36) NOT NULL UNIQUE,
    creation_time         BIGINT   NOT NULL,
    last_access_time      BIGINT   NOT NULL,
    max_inactive_interval INT      NOT NULL,
    expiry_time           BIGINT   NOT NULL,
    principal_name        VARCHAR(100)
);
CREATE INDEX spring_session_expiry_idx ON spring_session (expiry_time);
CREATE INDEX spring_session_principal_idx ON spring_session (principal_name);
CREATE TABLE spring_session_attributes (
    session_primary_id CHAR(36)     NOT NULL REFERENCES spring_session (primary_id) ON DELETE CASCADE,
    attribute_name     VARCHAR(200) NOT NULL,
    attribute_bytes    BYTEA        NOT NULL,
    PRIMARY KEY (session_primary_id, attribute_name)
);
