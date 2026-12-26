# Design decisions

Each section gives the problem, the choice, and what it costs.

## Money is a whole number of cents

Floating point can't store 0.10 exactly. Amounts are `BIGINT` minor units, and the API refuses `10.5` rather than rounding it.

## Every movement is a debit and a credit

A balance alone can't explain itself. Each transfer writes two ledger entries, and the stored balance is a cached total of an account's entries. At commit, a PostgreSQL trigger checks that the two entries match the transfer. Other triggers refuse updates and deletes, so a mistake is fixed with a reversal.

**Cost:** extra writes and trigger work on each transfer.

## Accounts are locked, in a fixed order

Two transfers can both read a balance of $100 and both spend it. `SELECT ... FOR UPDATE` makes the second wait. Locks are always taken in account id order; otherwise A→B and B→A could each hold what the other needs.

**Alternative:** optimistic locking with a version column and retries. It avoids waiting when conflicts are rare, but busy accounts would retry repeatedly.

**Cost:** transfers touching the same account run one at a time. Deposits share one funding account per currency, so they queue behind each other. Splitting that account into several would fix it.

## Retries are safe

A client that times out can't tell whether its payment worked. It sends the same `Idempotency-Key` again and gets the original transfer back.

The key is inserted in the same transaction as the transfer. If two identical requests arrive together, the second insert waits for the first transaction to finish. If the first commits, the second returns its transfer. If the first rolls back, the second goes ahead. A key reused for a different request is refused.

**Choice worth knowing:** failed attempts don't use up the key, so a client can add funds and retry with the same one.

## Events go through an outbox

Saving to PostgreSQL and then sending to Kafka can fail in between, which loses the event. Sending first can announce a transfer that never happened. Instead, the event is saved in the transfer's own transaction, and a publisher sends it afterwards.

- **Delivery is at least once.** If the publisher dies after Kafka accepts an event but before recording that, it sends the event again. The consumer ignores duplicates by event id.
- **Order holds per account.** Event ids are assigned while the account is locked, only one publisher runs at a time, and the account id is the Kafka key. If a send fails partway through a batch, a later event can still land before the retry, so the consumer sorts by ledger entry id instead of trusting arrival order.

**Alternative:** Debezium reading the database log. It has lower delay, but adds Kafka Connect and a replication slot to operate.

**Cost:** polling adds up to 200 ms of delay, and a single publisher limits throughput. The publisher also holds a database transaction open while it waits for Kafka, for at most about 6 seconds per attempt.

## Unprocessable events step aside

The activity service retries a failing event with growing pauses, then moves it to a dead-letter topic so the events behind it can continue. Unreadable messages go there immediately, and so do well-formed messages with impossible values (a negative amount, an unknown direction or transfer type): they are rejected while parsing, never recorded in an account's history, and database check constraints mirror the same rules. An operator replays dead letters after fixing the cause.

Duplicates are harmless at two levels: a redelivered event repeats its event id, and the same ledger entry republished under a fresh event id still collides on the entry id. Either way the insert does nothing instead of failing.

## Access

- Tokens are checked for signature, expiry, issuer and audience.
- Customers only reach their own accounts. Someone else's account returns 404, the same as one that doesn't exist.
- Deposits, reversals, reconciliation and replay need the operator role.
- Metrics and health use a separate port that Docker Compose doesn't publish.

## Not production-ready

- One Kafka broker, with no TLS or login between services.
- Local tokens come from a script. A real system would use an identity provider and rotate keys.
- No rate limiting, audit log of operator actions, or currency conversion.
- Idempotency keys are kept forever. A real system would expire them.
