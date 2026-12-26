CREATE TABLE activity_entries (
    -- The primary key is what makes a repeated event harmless.
    event_id            UUID PRIMARY KEY,
    entry_id            BIGINT       NOT NULL UNIQUE,
    transfer_id         UUID         NOT NULL,
    transfer_type       VARCHAR(20)  NOT NULL,
    account_id          UUID         NOT NULL,
    owner_id            VARCHAR(100) NOT NULL,
    direction           VARCHAR(6)   NOT NULL,
    amount_minor        BIGINT       NOT NULL,
    currency            VARCHAR(3)   NOT NULL,
    balance_after_minor BIGINT       NOT NULL,
    description         VARCHAR(200),
    occurred_at         TIMESTAMPTZ  NOT NULL
);
CREATE INDEX activity_by_account_idx ON activity_entries (owner_id, account_id, entry_id DESC);
CREATE INDEX activity_debits_idx ON activity_entries (account_id, occurred_at) WHERE direction = 'DEBIT';

CREATE TABLE velocity_alerts (
    account_id   UUID         NOT NULL,
    owner_id     VARCHAR(100) NOT NULL,
    minute       TIMESTAMPTZ  NOT NULL,
    debit_count  INT          NOT NULL,
    -- At most one alert per account per minute.
    PRIMARY KEY (account_id, minute)
);
