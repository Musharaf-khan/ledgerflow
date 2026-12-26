-- Money is always a whole number of minor units (cents).

CREATE TABLE accounts (
    id             UUID PRIMARY KEY,
    owner_id       VARCHAR(100) NOT NULL,
    name           VARCHAR(100) NOT NULL,
    currency       VARCHAR(3)   NOT NULL,
    balance_minor  BIGINT       NOT NULL DEFAULT 0,
    system_account BOOLEAN      NOT NULL DEFAULT FALSE,
    created_at     TIMESTAMPTZ  NOT NULL,
    -- Last line of defence against overdrafts. System accounts represent the
    -- outside world, so they go negative when money enters the ledger.
    CONSTRAINT balance_not_negative CHECK (system_account OR balance_minor >= 0)
);
CREATE INDEX accounts_owner_idx ON accounts (owner_id, created_at);
CREATE UNIQUE INDEX one_system_account_per_currency ON accounts (currency) WHERE system_account;

CREATE TABLE transfers (
    id                     UUID PRIMARY KEY,
    type                   VARCHAR(20)  NOT NULL CHECK (type IN ('TRANSFER', 'DEPOSIT', 'REVERSAL')),
    source_account_id      UUID         NOT NULL REFERENCES accounts (id),
    destination_account_id UUID         NOT NULL REFERENCES accounts (id),
    amount_minor           BIGINT       NOT NULL CHECK (amount_minor > 0),
    currency               VARCHAR(3)   NOT NULL,
    description            VARCHAR(200),
    -- UNIQUE means a transfer can be reversed at most once.
    reverses_transfer_id   UUID UNIQUE REFERENCES transfers (id),
    created_by             VARCHAR(100) NOT NULL,
    created_at             TIMESTAMPTZ  NOT NULL,
    CHECK (source_account_id <> destination_account_id),
    CHECK ((type = 'REVERSAL') = (reverses_transfer_id IS NOT NULL))
);

CREATE SEQUENCE ledger_entries_seq INCREMENT BY 1;
CREATE TABLE ledger_entries (
    id                  BIGINT PRIMARY KEY DEFAULT nextval('ledger_entries_seq'),
    transfer_id         UUID        NOT NULL REFERENCES transfers (id),
    account_id          UUID        NOT NULL REFERENCES accounts (id),
    direction           VARCHAR(6)  NOT NULL CHECK (direction IN ('DEBIT', 'CREDIT')),
    amount_minor        BIGINT      NOT NULL CHECK (amount_minor > 0),
    balance_after_minor BIGINT      NOT NULL,
    created_at          TIMESTAMPTZ NOT NULL,
    UNIQUE (transfer_id, direction)
);
CREATE INDEX ledger_entries_account_idx ON ledger_entries (account_id, id DESC);

-- History is append-only.
CREATE FUNCTION reject_change() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION '% is append-only; post a reversal instead', TG_TABLE_NAME;
END $$;
CREATE TRIGGER ledger_entries_append_only BEFORE UPDATE OR DELETE ON ledger_entries
    FOR EACH ROW EXECUTE FUNCTION reject_change();
CREATE TRIGGER transfers_append_only BEFORE UPDATE OR DELETE ON transfers
    FOR EACH ROW EXECUTE FUNCTION reject_change();

-- At commit, every transfer must have exactly one debit on its source and one
-- credit on its destination, both for the transfer's amount.
CREATE FUNCTION check_transfer_balanced() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE
    t_id UUID;
    ok   BOOLEAN;
BEGIN
    IF TG_TABLE_NAME = 'transfers' THEN t_id := NEW.id; ELSE t_id := NEW.transfer_id; END IF;
    SELECT count(*) = 2
       AND count(*) FILTER (WHERE e.direction = 'DEBIT'  AND e.account_id = t.source_account_id      AND e.amount_minor = t.amount_minor) = 1
       AND count(*) FILTER (WHERE e.direction = 'CREDIT' AND e.account_id = t.destination_account_id AND e.amount_minor = t.amount_minor) = 1
      INTO ok
      FROM transfers t JOIN ledger_entries e ON e.transfer_id = t.id
     WHERE t.id = t_id;
    IF NOT ok THEN RAISE EXCEPTION 'transfer % is not balanced', t_id; END IF;
    RETURN NULL;
END $$;
CREATE CONSTRAINT TRIGGER transfers_balanced AFTER INSERT ON transfers
    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION check_transfer_balanced();
CREATE CONSTRAINT TRIGGER ledger_entries_balanced AFTER INSERT ON ledger_entries
    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION check_transfer_balanced();

-- The primary key is what makes a retried request safe.
CREATE TABLE idempotency_records (
    caller_id    VARCHAR(100) NOT NULL,
    idem_key     VARCHAR(100) NOT NULL,
    request_hash VARCHAR(64)  NOT NULL,
    transfer_id  UUID         NOT NULL REFERENCES transfers (id) DEFERRABLE INITIALLY DEFERRED,
    created_at   TIMESTAMPTZ  NOT NULL DEFAULT now(),
    PRIMARY KEY (caller_id, idem_key)
);

CREATE SEQUENCE outbox_events_seq INCREMENT BY 1;
CREATE TABLE outbox_events (
    id           BIGINT PRIMARY KEY DEFAULT nextval('outbox_events_seq'),
    event_id     UUID         NOT NULL UNIQUE,
    event_key    VARCHAR(100) NOT NULL,
    payload      TEXT         NOT NULL,
    created_at   TIMESTAMPTZ  NOT NULL,
    published_at TIMESTAMPTZ
);
CREATE INDEX outbox_unpublished_idx ON outbox_events (id) WHERE published_at IS NULL;

INSERT INTO accounts (id, owner_id, name, currency, system_account, created_at) VALUES
    ('00000000-0000-0000-0000-000000000001', 'system', 'External funding USD', 'USD', TRUE, now()),
    ('00000000-0000-0000-0000-000000000002', 'system', 'External funding EUR', 'EUR', TRUE, now()),
    ('00000000-0000-0000-0000-000000000003', 'system', 'External funding GBP', 'GBP', TRUE, now());
