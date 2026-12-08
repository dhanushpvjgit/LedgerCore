# LedgerCore: Week 5 snapshot

**Author:** Dhanush

A double-entry accounting ledger for Java 21 / Spring Boot 3 / PostgreSQL / Kafka. This archive is the **Week 5** state of the project
and contains everything from Weeks 1-4.

| Week | Adds |
|---|---|
| 1 | Schema, accounts, immutable journal, balanced-entry invariants (Java + PostgreSQL triggers) |
| 2 | Idempotency keys, pessimistic + optimistic locking, concurrency tests |
| 3 | Transactional outbox, Kafka relay, idempotent consumer, dead-letter topic |
| 4 | Saga transfers (reserve, post, confirm), compensation, crash recovery, failure injection |
| **5** | **JWT security with roles, balance-as-of, statements, balance snapshots, reconciliation** |
| 6 | Observability, load tests, CI, full docs (next archive) |

## Run

```bash
docker compose up --build        # PostgreSQL + Kafka + API on http://localhost:8080
```

Every API call now needs a bearer token. For local exploration the compose file enables a demo token endpoint:

```bash
TOKEN=$(curl -s -X POST localhost:8080/api/v1/auth/dev-token -H 'Content-Type: application/json' \
  -d '{"subject":"dhanush","roles":["OPERATOR"]}' | sed 's/.*"token":"\([^"]*\)".*/\1/')
curl -H "Authorization: Bearer $TOKEN" localhost:8080/api/v1/accounts
```

Running with Maven instead of Docker: `export JWT_SECRET=<at least 32 bytes>` and `export DEV_TOKEN_ENABLED=true`.
The application will not start without a JWT secret.

## New endpoints

| Method | Route | Roles |
|---|---|---|
| GET | `/api/v1/accounts/{id}/balance[?asOf=ISO-8601]` | any |
| GET | `/api/v1/accounts/{id}/statement?from=...&to=...` | any |
| POST / GET | `/api/v1/reconciliation/runs`, `/runs/{id}` | auditor, operator |
| POST | `/api/v1/auth/dev-token` | only when `DEV_TOKEN_ENABLED=true` |

The full role matrix is in `docs/security.md`.

## Test

```bash
mvn clean verify
```

Unit tests need only a JDK. Integration tests use Testcontainers (PostgreSQL, Kafka) and are skipped when Docker is unavailable.

See `docs/weekly/week-5.md`, `docs/security.md`, `docs/adr-saga.md`, `docs/adr-outbox.md` and `docs/concurrency.md`.
