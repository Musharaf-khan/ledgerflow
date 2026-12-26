# LedgerFlow

A payment ledger that keeps money correct when requests race, clients retry and Kafka goes down.

**Java 21 · Spring Boot 4.2 · PostgreSQL 18 · Apache Kafka 4.4 · Testcontainers · Docker · GitHub Actions**

```text
client ──▶ ledger-service ──▶ PostgreSQL: balances, entries and outgoing events
                                   │        (saved in one transaction)
                                   ▼
                             outbox publisher ──▶ Kafka ──▶ activity-service ──▶ its own database
                                                    ▲              │
                                                    │              ▼ after failed retries
                                                    └─ replay ─ dead-letter topic
```

- **ledger-service** moves money: accounts, transfers, deposits and reversals, as double-entry records that can't be edited.
- **activity-service** builds each account's history from events and flags unusually frequent transfers.

## What it guarantees, and how that's tested

| Guarantee | Test |
|---|---|
| Money can't be spent twice | 50 transfers race for a balance that covers 10; exactly 10 succeed |
| A retried payment happens once | 20 threads send the same `Idempotency-Key`; one transfer is made |
| Opposite transfers don't deadlock | 100 transfers in both directions between two accounts |
| Balances always match the entries | Checked after every ledger-service test |
| No event is lost when Kafka stops | 100 transfers with Kafka down, then the ledger service is force-killed; every event is recorded once |
| A bad event doesn't block others | Unreadable events go to the dead-letter topic; failed ones can be replayed |
| An impossible event never enters history | Negative amounts and unknown directions/types go to the dead-letter topic unrecorded; the same entry under a fresh event id is still a duplicate |

Tests use real PostgreSQL and Kafka in containers. Removing the account lock makes the concurrency tests fail, and locking accounts in request order makes PostgreSQL report deadlocks.

## Load test

20 clients sent transfers between 100 random accounts for 40 seconds. Everything, including the load generator, ran on one 8 GB Apple M3 Mac.

| Result | Value |
|---|---|
| Transfers | 67,162 (about 1,650 per second) |
| Failed | 0 |
| Response time | 10.6 ms median, 22.6 ms 95th percentile, 31.0 ms 99th percentile |
| Balances wrong afterwards | 0 |

The activity service needed about 11 more seconds to catch up. It handles events one at a time, so batching inserts would be the first improvement.

## Run it

You need Docker, Python 3 and OpenSSL.

```bash
scripts/setup.sh                       # local keys and passwords, never committed
docker compose up --build -d --wait
scripts/demo.sh                        # deposit, transfer, retry, refusals, reversal
scripts/outage-test.sh                 # stop Kafka, kill the service, check nothing was lost
```

- API docs: http://localhost:8080/swagger-ui.html. Get a token with `scripts/token.sh alice`.
- Monitoring: `docker compose --profile monitoring up -d`, then open Grafana at http://localhost:3000. The user is `admin` and the password is in `.env`.
- Tests: `./mvnw verify` (needs Java 21 and Docker)
- Load test: `k6 run -e CUSTOMER=$(scripts/token.sh load) -e OPERATOR=$(scripts/token.sh ops OPERATOR) load/transfers.js`

## Main endpoints

| Endpoint | Who | What |
|---|---|---|
| `POST /api/v1/accounts` | Customer | Open an account |
| `POST /api/v1/transfers` | Customer | Send money; needs an `Idempotency-Key` header |
| `GET /api/v1/accounts/{id}/entries` | Customer | Ledger entries, newest first |
| `POST /api/v1/deposits` | Operator | Add outside funds |
| `POST /api/v1/transfers/{id}/reversal` | Operator | Undo a transfer |
| `GET /api/v1/admin/reconciliation` | Operator | Recheck every balance |
| `GET /api/v1/activity/{accountId}` (port 8081) | Customer | History built from events |
| `POST /api/v1/admin/dead-letters/replay` (port 8081) | Operator | Retry failed events |


