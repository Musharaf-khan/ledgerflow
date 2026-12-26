-- The consumer validates events before inserting (see AccountEntryPosted).
-- These checks are the last line of defence, mirroring the ledger's own
-- constraints, so an impossible entry cannot be recorded even if a future
-- code path forgets to validate. Adding them fails if existing rows already
-- violate them, which is deliberate: that data needs a human decision.
ALTER TABLE activity_entries
    ADD CONSTRAINT activity_entry_id_positive CHECK (entry_id > 0),
    ADD CONSTRAINT activity_transfer_type_known
        CHECK (transfer_type IN ('TRANSFER', 'DEPOSIT', 'REVERSAL')),
    ADD CONSTRAINT activity_direction_known CHECK (direction IN ('DEBIT', 'CREDIT')),
    ADD CONSTRAINT activity_amount_positive CHECK (amount_minor > 0),
    ADD CONSTRAINT activity_currency_code CHECK (currency ~ '^[A-Z]{3}$');

ALTER TABLE velocity_alerts
    ADD CONSTRAINT velocity_debit_count_positive CHECK (debit_count > 0);
