# Bank Management — Ledger & Payments Engine

Java 17 · Spring Boot 4 · MySQL 8 · RabbitMQ · React + TypeScript
A personal learning project: a small banking backend built to be **correct under concurrency**, with real double-entry accounting, idempotent payments, reliable events and measured performance.

---

## 1. Goals

**Learning goals**
- Master Spring Boot, JPA/Hibernate, transactions and locking on a real problem.
- Understand double-entry accounting and why banks use it.
- Make money operations safe: no double spend, no lost money, no duplicate payments.
- Learn messaging properly: outbox, at-least-once delivery, idempotent consumers.
- Learn Spring Security with JWT (RS256), refresh-token rotation and roles.
- Learn to test concurrency and to measure performance (k6, metrics).

**Project goals**
- 4 services + 1 gateway, built one at a time.
- Every money movement is a balanced journal entry. A nightly job proves it.
- A concurrency test and a load test show there is no double spend.

**Non-goals (v1)**
- Cards, loans, multi-currency transfers, foreign exchange, scheduled transfers, beneficiaries (see §20 Stretch goals).
- Real payment networks, real KYC documents, production hosting.

---

## 2. Technology Stack

| Layer | Technology |
|---|---|
| Language | Java 17 (upgrade to 21 as an experiment in Phase 6) |
| Framework | Spring Boot 4.x (Spring Framework 7, Jakarta EE 11, Hibernate 7, Jackson 3), Spring Web MVC, Spring Data JPA, Spring Security (OAuth2 Resource Server) |
| Spring Cloud | The release train that matches your Boot 4 version (2025.1.x or newer). Only Gateway is used |
| Database | MySQL 8, one schema per service, Flyway migrations |
| Messaging | RabbitMQ (native install), Spring AMQP, publisher confirms |
| Sync calls | Spring HTTP interface clients (`@HttpExchange` on `RestClient`) + Resilience4j (circuit breaker). The timeouts are set on the HTTP client itself: Resilience4j's `TimeLimiter` would need an extra thread per call and lose the correlation id. Not OpenFeign: it is in maintenance mode |
| Gateway | Spring Cloud Gateway (WebFlux variant). Rate limiting: a small custom `GlobalFilter` using Bucket4j in memory (Bucket4j has no ready-made gateway filter) |
| Scheduling | `@Scheduled` + ShedLock (MySQL) |
| Observability | Actuator, Micrometer metrics, Micrometer Tracing exported to Zipkin, Boot's structured logging with correlation id |
| API docs | springdoc-openapi 3.x (the line for Boot 4), Swagger UI per service |
| Tests | JUnit 5, AssertJ, Mockito, MockMvc, WireMock, Awaitility, real MySQL test schemas |
| Load tests | k6 |
| Data (Phase 9, §21) | Python, pandas, pyarrow (Parquet), SciPy, scikit-learn, imbalanced-learn, Jupyter, Prefect (workflow), pytest, ruff; Metabase for the dashboard |
| Big data and ML (Phase 10, §22) | WSL2 + Ubuntu; Hadoop (HDFS, YARN), Spark (PySpark, Structured Streaming, MLlib), Kafka (KRaft), Redis; XGBoost, MLflow; FastAPI for scoring-service |
| Deep learning, graphs, cloud (Phase 11, §23) | PyTorch (CPU), SHAP; Neo4j Community + Graph Data Science, MongoDB Community; Docker Desktop, Docker Compose, Caddy, GitHub Container Registry; Azure for Students; Ollama (optional) |
| Frontend | React + TypeScript + Vite, MUI, RTK Query, React Hook Form + zod |
| Build | Maven multi-module |

Not used on purpose in v1: Eureka and Config Server (fixed URLs and environment variables are enough for 4 services), Tailwind (conflicts with MUI), H2 (does not run MySQL migrations faithfully).

### Spring Boot 4 notes

- **Check the versions on start.spring.io** before Phase 0. Keep Boot, Spring Cloud and springdoc versions matched, and let the parent POM / BOMs manage library versions instead of pinning them by hand.
- Boot 4 is **modular**: many auto-configurations need their own starter (for example `spring-boot-starter-flyway`, plus `flyway-mysql` for MySQL). If a feature silently "does nothing", check the starter first.
- **Jackson 3**: the main package is now `tools.jackson…`. The annotations (`@JsonProperty`…) keep the `com.fasterxml.jackson.annotation` package. Many blog posts still show Jackson 2 code.
- The gateway starter is `spring-cloud-starter-gateway-server-webflux`.
- The resource-server starter is `spring-boot-starter-security-oauth2-resource-server` (the Boot 3 name `spring-boot-starter-oauth2-resource-server` is only an old alias).
- The RabbitMQ starter is `spring-boot-starter-rabbitmq`. In Boot 4.2 the old name, `spring-boot-starter-amqp`, is a different thing: the generic AMQP 1.0 client.
- Most tutorials online are still written for Boot 3. The ideas are the same; when a name or package differs, trust the official reference documentation.

---

## 3. Architecture

```
                 ┌──────────────┐
React (5173) ──► │ API Gateway  │ 8080   JWT check, routing, CORS, rate limit, denies /internal/**
                 └──────┬───────┘
        ┌───────────────┼────────────────┬─────────────────────┐
        ▼               ▼                ▼                     ▼
  auth-service    ledger-service    fraud-service      notification-service
     8081             8082              8083                  8084
   auth_db          ledger_db          fraud_db           notification_db
        │               │  ▲  │            │                    ▲
        │               │  │  └─ HTTP ─────┘ (pre-check)        │
        │               └──┼── HTTP ──► auth (KYC summary)       │
        │                  │                                     │
        └──── outbox ──► RabbitMQ (exchange banking.events) ◄────┘
                           ▲         │
                ledger outbox    fraud outbox
```

### Service map

| Service | Port | Schema | Owns |
|---|---|---|---|
| api-gateway | 8080 | — | Routing, token check, CORS, rate limits |
| auth-service | 8081 | auth_db | Users, credentials, tokens, roles, KYC status, JWKS |
| ledger-service | 8082 | ledger_db | Products, accounts, balances, journal, transfers, cash desk, freezes, reconciliation |
| fraud-service | 8083 | fraud_db | Rules, risk scoring, alerts |
| notification-service | 8084 | notification_db | In-app notifications, emails, preferences, SSE |
| frontend | 5173 | — | Customer and back-office UI |

### Core rules

1. **Balances and the journal live together** in ledger-service. Every money movement is one local database transaction, so there are no distributed sagas for money.
2. **Database per service.** No service reads another service's tables. Other entities are referenced by id only.
3. **Synchronous calls only when the answer is needed right now**: the fraud pre-check, and the KYC check when opening an account. Every HTTP client has a timeout and a circuit breaker. **Calls that move money are never retried blindly.**
4. **Events for everything else**, always published through a **transactional outbox**, in every producer.
5. **Every consumer is idempotent** (`processed_events` table).
6. **Money is `BigDecimal`**, `DECIMAL(19,2)`, with a currency code. Never `float` or `double`.
7. **Time**: store `Instant` (UTC). Business rules ("today", night hours, cron) use the zone `Africa/Casablanca` from configuration.
8. **Nothing financial is ever updated or deleted.** Corrections are new journal entries.

---

## 4. Double-Entry Accounting Model

### The idea

Every journal entry has two or more **postings**. Each posting is a DEBIT or a CREDIT on one account.
**Invariant: in every entry, total debits = total credits.**

From the bank's point of view, a customer's money is something the bank **owes**, so customer accounts are **LIABILITY** accounts.

| Account type | Normal side | Balance formula | Examples |
|---|---|---|---|
| ASSET | Debit | debits − credits | `CASH_VAULT_MAD` |
| EXPENSE | Debit | debits − credits | `INTEREST_EXPENSE_MAD` |
| LIABILITY | Credit | credits − debits | every customer account |
| EQUITY | Credit | credits − debits | `OWNER_EQUITY_MAD` |
| INCOME | Credit | credits − debits | `FEE_INCOME_MAD` |

**Trial balance** (checked nightly): Σ balances of debit-normal accounts = Σ balances of credit-normal accounts, per currency.

### System accounts (seeded by Flyway)

| Code | Type | Used for |
|---|---|---|
| `OWNER_EQUITY_MAD` | EQUITY | Initial capital |
| `CASH_VAULT_MAD` | ASSET | Cash deposits and withdrawals |
| `FEE_INCOME_MAD` | INCOME | Monthly fees |
| `INTEREST_EXPENSE_MAD` | EXPENSE | Interest paid to savings accounts |

Seed entry `OPENING_EQUITY`: Debit `CASH_VAULT_MAD` 10,000,000 / Credit `OWNER_EQUITY_MAD` 10,000,000.

**System accounts are never locked and have no cached balance.** Every deposit touches `CASH_VAULT_MAD`, so locking it would make all cash operations wait in one queue (the same goes for fee income and interest expense). Their postings are written without a lock, `balance_after` stays `NULL`, and their balance is computed from postings when needed (reports, reconciliation). Only customer accounts have a cached `balance` that must always be exact.

### Postings for each operation

| Operation | Debit | Credit |
|---|---|---|
| Cash deposit | CASH_VAULT | Customer |
| Cash withdrawal | Customer | CASH_VAULT |
| Transfer A → B | Customer A | Customer B |
| Monthly fee | Customer | FEE_INCOME |
| Monthly interest | INTEREST_EXPENSE | Customer |
| Reversal of entry X | Mirror of X (each debit becomes a credit and the reverse) | |

Example, transfer of 800 MAD from A to B:

```
Entry TRANSFER  ref=b2f9…
  DEBIT   customer A   800.00
  CREDIT  customer B   800.00
  ------------------------------
  debits 800.00 = credits 800.00 ✔
```

### Implementation rule

All postings go through **one class**, for example `PostingService.post(JournalEntryDraft draft)`, which:
1. Rejects the draft if debits ≠ credits, if an amount ≤ 0 or has more than 2 decimals, or if the currencies differ.
2. Locks the **customer** accounts involved (`SELECT … FOR UPDATE`) **ordered by account id** to prevent deadlocks. This must be the first database statement of the transaction (see §5.2). System account ids must **not even appear** in that query: InnoDB locks every row a locking read *looks at*, before a `WHERE kind = 'CUSTOMER'` filter throws it away. With the vault's id in the list, every deposit asked for an exclusive lock on `CASH_VAULT_MAD`, and since each deposit also holds a shared lock on it until commit (the `postings` foreign-key check), all deposits queued behind each other (found by concurrency test 5). So the ids of the system accounts (seeded, they never change) are loaded once at startup (`SystemAccountIds`), and PostingService removes them before locking. A guard fails the posting if an account that was not locked turns out to be a customer account.
3. Checks the rules for each customer account (status, freezes, overdraft).
4. Inserts the entry and its postings, updates the cached balances of customer accounts, and stores `balance_after` on their postings (system-account postings keep `NULL`).
5. Runs inside the caller's transaction, which also writes the business row (transfer, cash operation) and the outbox event.

No other code may change a balance.

---

## 5. Cross-Cutting Design

### 5.1 Idempotency

**API level** (`Idempotency-Key` header, required on every money-moving POST):

```
idempotency_records: scope + key (unique), request_hash, response_status, response_body
scope = "<operation>:<userId>"  e.g. "transfer:15", "cash:7"
```

1. Look up `(scope, key)`.
   - Found with the same request hash → return the stored response.
   - Found with a different hash → `409 IDEMPOTENCY_KEY_REUSED`.
2. Not found → do the work. In the **same database transaction**, insert the idempotency record with the final response.
3. If two identical requests race, the second one fails on the unique key, its transaction rolls back (so no money moves twice), and it returns the stored response of the first one. After a duplicate-key error InnoDB already holds a **shared** lock on the existing row, so the stored response is read with `FOR SHARE`, never `FOR UPDATE`: if two losers both asked for the exclusive lock, each would wait for the other's shared lock, a deadlock (concurrency test 3 found this). Only an **expired** record that gets overwritten needs the exclusive lock; that is rare (same key reused after 7 days, by racing requests) and a deadlock there just makes one request fail and be retried.
4. **Every outcome that creates a business record is stored**: COMPLETED, ON_HOLD, REJECTED and FAILED transfers, and cash operations (including PENDING_APPROVAL). A retry then gets the same answer and never triggers a second fraud check or a second transfer. Validation errors (400) and 503s are not stored, so they can be retried.
5. Records expire after 7 days (nightly cleanup).

Reversals (`POST /api/journal-entries/{id}/reverse`) don't take an `Idempotency-Key`: they are idempotent by nature, because `reverses_entry_id` is unique. A retry gets `409 ALREADY_REVERSED` and no money moves twice.

**Ledger level**: each journal entry has a unique `(source, source_ref)`. Client keys are never used directly as `source_ref`, so they cannot collide with internal references.

| Source | source_ref |
|---|---|
| TRANSFER | transfer reference (UUID) |
| CASH_DESK | cash operation reference (UUID) |
| MONTHLY_FEE | `{accountId}:{yyyy-MM}` |
| MONTHLY_INTEREST | `{accountId}:{yyyy-MM}` |
| REVERSAL | original entry reference |
| SEED | `OPENING_EQUITY` |

### 5.2 Concurrency

- **v1: pessimistic locking.** `SELECT … FOR UPDATE` on the involved **customer** accounts, always in ascending id order. It's simple and correct. System accounts are not locked (§4).
- **Isolation level `READ COMMITTED`** on every transaction that posts money (`@Transactional(isolation = Isolation.READ_COMMITTED)`). MySQL's default, REPEATABLE READ, freezes a snapshot at the first plain read, so a later `SUM(...)` for the daily limit could miss a transfer that committed while we were waiting for the lock.
- **Lock first.** The `FOR UPDATE` query is the first statement of the posting transaction. Read-only checks (ownership, product, currency) run **before** it, in their own read-only transaction.
- **No stale entities.** Set `spring.jpa.open-in-view=false`. Inside the posting transaction, load accounts **only** through the locking query. If an account could already be in the persistence context, call `entityManager.refresh(account, LockModeType.PESSIMISTIC_WRITE)`. Otherwise Hibernate can hand back the old object with the old balance even though the row is locked. Note: when the row is already locked by the `FOR UPDATE` query, Hibernate does this refresh with a **plain** `SELECT` (no lock clause). That is correct only because the transaction is READ COMMITTED: a plain read then returns the latest committed row. Under REPEATABLE READ it returns the old snapshot (see `docs/results/isolation-experiment.md`).
- Accounts also have `@Version` so that non-posting updates (limits, closing) can't overwrite each other.
- **Phase 6 experiment (task 6.7)**: new transfers can use **optimistic locking with retry** instead, behind the setting `banking.transfer.locking` (default `pessimistic`). Design in §8.5 "Optimistic mode"; everything else keeps the locks above.
- Daily limits are checked **after** the source account is locked, so two parallel transfers can't both slip under the limit.
- **Foreign keys lock too.** Inserting a row whose foreign key points to `ledger_accounts` (a `transfers` row has two) makes InnoDB take a **shared lock on each parent account row**, in column order (`from`, then `to`), not in id order. So a transaction that saves a FAILED, ON_HOLD or REJECTED transfer could hold S on B and wait for A while a money transaction holds X on A and waits for B: a deadlock (concurrency test 2 found exactly this). Rule: **every transaction that inserts rows pointing at customer accounts first locks those accounts in ascending id order**: `FOR UPDATE` for money transactions, `FOR SHARE` for the others (they only need the accounts not to change; shared locks don't block each other).

### 5.3 Freezes (debit block)

A freeze **blocks outgoing money only**. Incoming credits, refunds and reversals still work.

```
account_freezes: type (MANUAL | FRAUD | NEGATIVE_BALANCE), reason, external_ref, created_by, released_at, released_by
```

- An account is frozen while it has **at least one** unreleased freeze.
- Releasing one freeze does not release the others.
- Events: `account.frozen` is written for **every** new freeze. `account.unfrozen` is written only when the **last** active freeze is released, so it is never sent while the account still can't send money. Both use the freeze as the aggregate (`account_freeze:{id}`, version 1 = created, 2 = released).
- `FRAUD` freezes are linked to the alert id (`external_ref`). Resolving the alert as FALSE_POSITIVE releases exactly that freeze. CONFIRMED_FRAUD keeps it: the account was really misused, so it stays frozen until an ADMIN releases it by hand (task 5.8).
- `NEGATIVE_BALANCE` is added automatically when a bank-initiated correction (a reversal) pushes the balance below `−overdraftLimit`. It is released automatically when the balance recovers (any posting that brings it back to `≥ −overdraftLimit`). Both happen inside `PostingService`, in the posting's own transaction, and write the usual `account.frozen` / `account.unfrozen` events. There is at most one active `NEGATIVE_BALANCE` freeze per account.

### 5.4 Transactional outbox (every producer)

```
outbox_events: event_id (UUID, unique), aggregate_type, aggregate_id, aggregate_version,
               event_type, routing_key, payload MEDIUMTEXT, status (PENDING|SENT|FAILED),
               attempts, next_attempt_at, created_at, sent_at, trace_context
index idx_outbox_pending (status, id)      -- the publisher's query, see below
```

- The event row is inserted in the same transaction as the business change.
- `payload` holds the whole envelope (§5.5) as **text**, not as a `JSON` column: MySQL's JSON type turns decimal numbers into floating point (100.10 → 100.1), and a big amount loses digits.
- A publisher runs every second: `SELECT … WHERE status='PENDING' AND next_attempt_at <= now ORDER BY id LIMIT 100 FOR UPDATE SKIP LOCKED`, publishes with **publisher confirms**, and marks the rows SENT only after the broker confirms. The batch size is the setting `banking.outbox.batch-size` (default 100; ledger-service, the busy producer, uses 500: at 100 it falls minutes behind a load test, at 500 it keeps up, task 6.9).
- **The index is `(status, id)`**, so MySQL jumps to the first PENDING row and reads them in `id` order: a batch reads about as many rows as it sends. The first index, `(status, next_attempt_at, id)`, could not give `id` order (the range on `next_attempt_at` sits between `status` and `id`), so MySQL walked the whole table from its first row instead: after a day of load tests, 357,098 SENT rows read for every batch of 100 (4 s), and the outbox got slower the bigger the table grew (task 6.9, `docs/results/outbox-experiment.md`). Retries with a later `next_attempt_at` are filtered row by row; there are few. The query says `FORCE INDEX (idx_outbox_pending)`: ledger's `idx_outbox_sent (status, sent_at)` also starts with `status`, MySQL rates both the same, and with that one it reads and sorts *every* PENDING row to keep one batch.
- That transaction is **READ COMMITTED**. With MySQL's default (REPEATABLE READ), `FOR UPDATE` also locks the gaps between the rows, and a transfer inserting its own outbox row would wait for RabbitMQ.
- **No ShedLock** here: `SKIP LOCKED` already lets two instances publish side by side without sending the same row twice.
- **Refused by RabbitMQ** (it was reachable and said no) → exponential backoff: 2 s, 4 s, 8 s… at most 5 minutes. After 10 attempts the row becomes FAILED and an error is logged and counted in metrics (`outbox_failed_total`).
- **RabbitMQ unreachable or not answering** (5 s per batch) → not counted as an attempt; the rows stay PENDING and are tried again every second. An outage says nothing about the event. If it counted, about a quarter of an hour without RabbitMQ would turn every waiting event into FAILED.
- A batch is sent on one channel, in `id` order. Order is still not guaranteed after a retry, so consumers use `aggregateVersion` (§5.5).
- Turned on per service by importing `OutboxPublisherConfiguration` (common-web).
- Delivery is **at least once**, so consumers must deduplicate.
- **Tracing** (task 6.2): `trace_context` keeps the trace headers of the request that wrote the event (`traceparent=…`, NULL outside a trace). The publisher sends later, from its timer, where that trace is gone: it opens a short `publish <event type>` span inside the saved trace and puts that span's `traceparent` on the message. Listeners have observation on (`EventConsumerConfiguration`), so each delivery continues the same trace. Spring's own RabbitTemplate observation stays off: it would use the timer's context. A trace header that doesn't fit means "no trace", never a failed business transaction.

### 5.5 Event envelope

```java
public record EventEnvelope<T>(
    UUID eventId,
    String eventType,        // "transfer.completed", the same as the routing key (§11)
    int schemaVersion,       // 1
    Instant occurredAt,
    String producer,         // "ledger-service"
    String aggregateId,      // "transfer:120"
    long aggregateVersion,   // lets consumers ignore out-of-order updates
    T payload) {}
```

Consumers:
1. Check `processed_events (consumer, event_id)`. If already processed, ack and skip.
2. Apply the effect and insert into `processed_events` **in the same transaction**.
3. For state copies (like the user directory), ignore events whose `aggregateVersion` is older than the stored one. When different events carry different fields, keep one version per group of fields (see §10, user directory).

Listeners start with the service; a test profile can set `banking.messaging.listeners.auto-startup: false` so only the test that needs a listener turns it on, in a context of its own that is closed afterwards (fraud-service does, because some of its tests read the raw queue). The switch only covers the context's first start: Spring Framework 7 pauses cached test contexts and restarts them with `start()`, which starts every listener, so a test that reads a raw queue stops its context's listeners itself.

Shared code: `IdempotentConsumer` (common-web, turned on by importing `EventConsumerConfiguration`) does steps 1 and 2 in one transaction around a handler. If two copies run at the same moment, both pass step 1; the primary key lets only one insert its `processed_events` row, and the other one rolls back, effect included, and counts as "already handled". The handler does database work only (an email can't be rolled back, so it goes through `email_deliveries`).

### 5.6 Scheduled jobs

Every job is protected by **ShedLock** (except the outbox publisher, §5.4) and is safe to run twice (idempotent through `source_ref`, or because it only touches rows still in the state it changes).

- **ShedLock** uses the JDBC provider and the `shedlock` table, with the **database's clock** for `lock_until` (`usingDbTime()`), so two machines with slightly different clocks still agree on who holds the lock. `lockAtMostFor` is the safety net if a node dies while holding a lock.
- **Time comes from an injected `java.time.Clock`** (one `Clock` bean, UTC), never `Instant.now()` directly. Tests replace it with a `TestClock` that can be pinned to a fixed moment, so "48 h later" is one line instead of a 48 h wait. `ShedLock` keeps the database time: it is about coordination, not business time.
- Jobs that change many rows (hold expiry, cash approval expiry) handle **one row per transaction**, re-reading it with `FOR UPDATE` and checking its state again. A customer cancelling a hold at the same moment can't be overwritten, a bad row doesn't roll back the others, and locks stay short. Each run handles at most 500 rows; the next run continues.
- Cleanup deletes in batches of 1,000 rows, each its own transaction, so it never holds a big lock.
- `@EnableScheduling` is switched off in the `test` profile (`banking.jobs.scheduling-enabled=false`): a timer must not change data in the middle of a test. Tests call the jobs directly.

### 5.7 Audit log

`audit_log (actor_id, actor_role, action, target_type, target_id, details JSON, ip, created_at)` in auth-service and ledger-service. It's written in the same transaction as the action, for every staff action: KYC decisions, freezes, cash operations, approvals, reversals, limit changes, role changes.

---

## 6. Security

### 6.1 Tokens

- **Access token**: JWT signed with **RS256**, valid 10 minutes. Claims: `sub` (userId), `email`, `roles`, `iat`, `exp`, `jti`, and `pwdChange: true` when the user must change a temporary password. With that claim, the shared JWT converter grants **no roles**, so only `/auth/change-password` works.
- auth-service holds the **private key** and publishes the public key at `GET /.well-known/jwks.json`.
- The **gateway and every service** validate the token themselves (`spring-boot-starter-oauth2-resource-server`, `jwk-set-uri`). No service trusts identity headers from anyone.
- Services download the public key at the first token and cache it (2 s timeouts). If it can't be fetched, the answer is `503 SERVICE_UNAVAILABLE`: the token may be fine, we just can't check it.
- **Refresh token**: random 256-bit value, stored as SHA-256 hash, valid 7 days, sent as an `httpOnly; Secure; SameSite=Strict; Path=/auth` cookie.
- **Rotation with reuse detection**: each refresh revokes the old token and issues a new one in the same `family_id`. If a revoked token is used again, the **whole family is revoked** (it was probably stolen).
- Accepted trade-off: after a lock or role change, an existing access token stays valid until it expires (at most 10 minutes).

### 6.2 Service-to-service calls

- Internal endpoints live under `/internal/**`. The gateway **denies** this path (`404`, with or without a token) and removes `X-Service-Name` / `X-Service-Key` from every request coming from outside.
- The gateway's routes are an allow-list: a path that is not listed is `404`. It checks the token, not the roles; each service checks both again. If a service is down or takes longer than 10 s to start its answer, the gateway answers `503 SERVICE_UNAVAILABLE`. An answer that has begun is passed on piece by piece and not cut, so the live stream of §10 works through the gateway.
- The caller sends `X-Service-Name` + `X-Service-Key`. Each callee has its own list of allowed callers and keys (environment variables), so a leaked key only opens what that one caller may access.
- The list also names the endpoints each caller may use (`banking.service-keys.callers.<name>.endpoints`). Unknown caller, wrong key or an endpoint not on the caller's list → the same `401`. A missing key stops the callee at startup.
- `/internal/**` has its own security chain: an access token never works there, and a service key never works on `/api/**`.
- Locally, services bind to `127.0.0.1`.
- Stretch goal: OAuth2 client-credentials tokens instead of keys.

### 6.3 Roles

| Role | Can |
|---|---|
| CUSTOMER | Own profile, own accounts, transfers, own alerts, notifications |
| EMPLOYEE | KYC review, cash desk, freezes, held-transfer and alert review, customer search |
| ADMIN | Everything + products, limits, reversals, roles, staff creation, reconciliation, stats |

### 6.4 Other rules

- Passwords: BCrypt (strength 12). Never logged.
- Login protection: after 5 consecutive failures, the account is locked for 15 minutes. **Plus** a per-IP limit of 20 login attempts per minute at the gateway, so an attacker can't lock everyone. The IP is that of the real connection, never `X-Forwarded-For` (the client writes that one).
- **BCrypt runs outside any database transaction** (task 6.10). It takes ~250 ms on purpose. Inside the transaction it held one of auth-service's 10 database connections the whole time, so auth could do only 8–17 logins a second in the load test (`docs/results/baseline.md`, finding 2). A login is three steps:
  1. read the user without a lock (a short read);
  2. check the password with BCrypt, with no connection held;
  3. one short transaction locks the user row (`FOR UPDATE`) and decides **again** with the fresh row before counting anything.
  
  In step 3, a lockout that started meanwhile (a parallel guess was the 5th failure) → refused as locked, even with the right password, and not counted. A password changed meanwhile → "invalid", not counted (the check was against the old hash). So guesses are still counted one by one: never more than 5 tries. Unknown email and a lockout already running are decided in step 1, as before (BCrypt against a dummy hash for the unknown email, so the timing is the same).
- Accessing another user's resource returns **404**, not 403, so nobody can probe which ids exist.
- `GET /api/accounts/lookup` is rate limited (20 per minute per user, at the gateway) and never returns a balance.
- Over a limit → `429 RATE_LIMITED` with `Retry-After` (seconds).
- National ID: stored **encrypted** (AES-GCM) plus an **HMAC** column for the uniqueness check. Keys come from environment variables and are never committed.
- PII (email, national ID, account number) is masked in logs.
- Password-reset emails are sent **directly by auth-service**. The raw reset token never goes through RabbitMQ or any other database.
- Changing or resetting a password revokes all refresh tokens.

---

## 7. Auth Service (8081, auth_db)

### Data model

**users**: id, first_name, last_name, email (unique), password_hash, phone (unique), national_id_enc, national_id_hmac (unique), date_of_birth, language (`FR`|`EN`), role, status (`ACTIVE`|`LOCKED`|`DISABLED`), kyc_status (`PENDING`|`VERIFIED`|`REJECTED`), kyc_note, kyc_reviewed_by, kyc_reviewed_at, failed_login_attempts, locked_until, last_login_at, must_change_password (default false; true for staff and the seeded admin), version, created_at, updated_at

phone, national ID and date of birth are required at signup but **nullable in the table**: staff created by an admin (`POST /api/staff`) may not have them. MySQL's UNIQUE index allows many NULLs, so uniqueness still holds for real values. `national_id_enc` (AES-GCM, random IV) can't be unique; `national_id_hmac` (deterministic) is.

**refresh_tokens**: id, user_id, family_id, token_hash (unique), expires_at, revoked_at, replaced_by_id, created_at

**password_reset_tokens**: id, user_id, token_hash (unique), expires_at (30 min), used_at, created_at

Also: `audit_log`, `outbox_events`.

### Endpoints

| Method | Path | Access | Notes |
|---|---|---|---|
| POST | `/auth/signup` | Public | Creates CUSTOMER, KYC PENDING. Returns access token + sets refresh cookie |
| POST | `/auth/login` | Public | |
| POST | `/auth/refresh` | Cookie | Rotates the refresh token |
| POST | `/auth/logout` | Cookie | Revokes the token family |
| POST | `/auth/forgot-password` | Public | Always the same answer (no account enumeration) |
| POST | `/auth/reset-password` | Public | Single-use token. Revokes all sessions |
| POST | `/auth/change-password` | Logged in | Needs current password. Revokes other sessions |
| GET | `/.well-known/jwks.json` | Public | Public signing key |
| GET / PUT | `/api/users/me` | Logged in | After KYC is VERIFIED, name and date of birth are read-only (a changed one: `409 INVALID_STATE`). PUT takes all five editable fields: first name, last name, date of birth, phone, language |
| GET | `/api/users/{id}` | EMPLOYEE, ADMIN | |
| POST | `/api/users/search` | EMPLOYEE, ADMIN | Filters: query, role, status, kycStatus |
| PUT | `/api/users/{id}/kyc` | EMPLOYEE, ADMIN | `VERIFIED` or `REJECTED` + note (note required on reject) |
| PUT | `/api/users/{id}/role` | ADMIN | Not on yourself. Publishes `user.updated` |
| PUT | `/api/users/{id}/lock` · `/unlock` | ADMIN | Lock revokes refresh tokens. Not on yourself |
| POST | `/api/staff` | ADMIN | Create an EMPLOYEE or ADMIN with a temporary password (must change at first login). Publishes `user.registered` like a signup |
| GET | `/internal/users/{id}/summary` | Service key (ledger) | id, displayName (masked), status, kycStatus |

### Validation

| Field | Rule |
|---|---|
| email | Required, valid, unique, max 150 |
| password | Min 10 chars, upper, lower, digit; not equal to the current one |
| firstName, lastName | 2–50 chars |
| phone | E.164 format, unique |
| nationalId | 6–12 alphanumeric, unique |
| dateOfBirth | Customer must be at least 18 |

### Events produced
`user.registered`, `user.updated`, `user.status-changed`, `user.kyc-changed`, `user.password-changed`

`user.updated` is sent when the user edits their profile **and** when an admin changes their role. notification-service keeps the role in its user directory (§10) to decide who gets staff notifications; without this event, someone who is no longer staff would keep receiving them.

---

## 8. Ledger Service (8082, ledger_db)

### 8.1 Schema (Flyway, MySQL 8)

```sql
CREATE TABLE account_products (
  id                            BIGINT AUTO_INCREMENT PRIMARY KEY,
  code                          VARCHAR(30)   NOT NULL UNIQUE,   -- CURRENT, SAVINGS
  name                          VARCHAR(100)  NOT NULL,
  monthly_fee                   DECIMAL(19,2) NOT NULL DEFAULT 0,
  annual_interest_rate          DECIMAL(5,2)  NOT NULL DEFAULT 0,
  default_overdraft_limit       DECIMAL(19,2) NOT NULL DEFAULT 0,
  default_daily_transfer_limit  DECIMAL(19,2) NOT NULL,
  default_per_transfer_limit    DECIMAL(19,2) NOT NULL,
  max_accounts_per_user         INT           NOT NULL DEFAULT 1,
  active                        BOOLEAN       NOT NULL DEFAULT TRUE,
  created_at                    DATETIME(6)   NOT NULL,
  updated_at                    DATETIME(6)   NOT NULL,
  CONSTRAINT chk_limits CHECK (default_per_transfer_limit <= default_daily_transfer_limit)
);

CREATE TABLE ledger_accounts (
  id                    BIGINT AUTO_INCREMENT PRIMARY KEY,
  account_number        CHAR(24)      NULL UNIQUE,     -- customer accounts only
  system_code           VARCHAR(40)   NULL UNIQUE,     -- system accounts only
  kind                  VARCHAR(10)   NOT NULL,        -- CUSTOMER | SYSTEM
  type                  VARCHAR(10)   NOT NULL,        -- ASSET | LIABILITY | EQUITY | INCOME | EXPENSE
  owner_user_id         BIGINT        NULL,
  owner_display_name    VARCHAR(60)   NULL,            -- masked snapshot: "Yassine A."
  product_id            BIGINT        NULL,
  currency              CHAR(3)       NOT NULL,
  balance               DECIMAL(19,2) NOT NULL DEFAULT 0,   -- exact for CUSTOMER, not maintained for SYSTEM
  overdraft_limit       DECIMAL(19,2) NOT NULL DEFAULT 0,
  daily_transfer_limit  DECIMAL(19,2) NULL,
  per_transfer_limit    DECIMAL(19,2) NULL,
  status                VARCHAR(10)   NOT NULL,        -- ACTIVE | CLOSED
  opened_at             DATETIME(6)   NOT NULL,
  closed_at             DATETIME(6)   NULL,
  version               BIGINT        NOT NULL DEFAULT 0,
  created_at            DATETIME(6)   NOT NULL,
  updated_at            DATETIME(6)   NOT NULL,
  INDEX idx_owner (owner_user_id),
  CONSTRAINT fk_acc_product FOREIGN KEY (product_id) REFERENCES account_products(id)
);

CREATE TABLE journal_entries (
  id                 BIGINT AUTO_INCREMENT PRIMARY KEY,
  reference          CHAR(36)     NOT NULL UNIQUE,
  type               VARCHAR(20)  NOT NULL,  -- DEPOSIT, WITHDRAWAL, TRANSFER, FEE, INTEREST, REVERSAL, OPENING_EQUITY
  source             VARCHAR(20)  NOT NULL,
  source_ref         VARCHAR(100) NOT NULL,
  currency           CHAR(3)      NOT NULL,
  description        VARCHAR(255) NULL,
  reverses_entry_id  BIGINT       NULL UNIQUE,   -- an entry can be reversed only once
  created_by         BIGINT       NULL,
  created_at         DATETIME(6)  NOT NULL,
  UNIQUE KEY uk_source (source, source_ref),
  CONSTRAINT fk_reverses FOREIGN KEY (reverses_entry_id) REFERENCES journal_entries(id)
);

CREATE TABLE postings (
  id             BIGINT AUTO_INCREMENT PRIMARY KEY,
  entry_id       BIGINT        NOT NULL,
  account_id     BIGINT        NOT NULL,
  direction      VARCHAR(6)    NOT NULL,   -- DEBIT | CREDIT
  amount         DECIMAL(19,2) NOT NULL,
  balance_after  DECIMAL(19,2) NULL,        -- NULL for system-account postings
  created_at     DATETIME(6)   NOT NULL,
  CONSTRAINT chk_amount_positive CHECK (amount > 0),
  CONSTRAINT chk_direction CHECK (direction IN ('DEBIT', 'CREDIT')),
  CONSTRAINT fk_post_entry   FOREIGN KEY (entry_id)   REFERENCES journal_entries(id),
  CONSTRAINT fk_post_account FOREIGN KEY (account_id) REFERENCES ledger_accounts(id),
  INDEX idx_account_time (account_id, created_at)
);

CREATE TABLE transfers (
  id                BIGINT AUTO_INCREMENT PRIMARY KEY,
  reference         CHAR(36)      NOT NULL UNIQUE,
  user_id           BIGINT        NOT NULL,
  from_account_id   BIGINT        NOT NULL,
  to_account_id     BIGINT        NOT NULL,
  amount            DECIMAL(19,2) NOT NULL,
  currency          CHAR(3)       NOT NULL,
  description       VARCHAR(140)  NULL,
  status            VARCHAR(12)   NOT NULL,  -- COMPLETED | ON_HOLD | REJECTED | FAILED | CANCELLED | EXPIRED
  hold_reason       VARCHAR(20)   NULL,      -- FRAUD_REVIEW | FRAUD_UNAVAILABLE
  hold_expires_at   DATETIME(6)   NULL,
  fraud_decision    VARCHAR(10)   NULL,      -- ALLOW | REVIEW | BLOCK | UNCHECKED
  fraud_score       INT           NULL,
  failure_code      VARCHAR(40)   NULL,
  journal_entry_id  BIGINT        NULL,
  completed_at      DATETIME(6)   NULL,
  version           BIGINT        NOT NULL DEFAULT 0,
  created_at        DATETIME(6)   NOT NULL,
  updated_at        DATETIME(6)   NOT NULL,
  INDEX idx_from_time (from_account_id, created_at),
  INDEX idx_status_hold (status, hold_expires_at),
  INDEX idx_user_time (user_id, created_at)
);

CREATE TABLE cash_operations (
  id                BIGINT AUTO_INCREMENT PRIMARY KEY,
  reference         CHAR(36)      NOT NULL UNIQUE,
  type              VARCHAR(10)   NOT NULL,   -- DEPOSIT | WITHDRAWAL
  account_id        BIGINT        NOT NULL,
  amount            DECIMAL(19,2) NOT NULL,
  currency          CHAR(3)       NOT NULL,
  status            VARCHAR(20)   NOT NULL,   -- PENDING_APPROVAL | COMPLETED | REJECTED | FAILED | EXPIRED
  requested_by      BIGINT        NOT NULL,
  approved_by       BIGINT        NULL,
  failure_code      VARCHAR(40)   NULL,
  journal_entry_id  BIGINT        NULL,
  created_at        DATETIME(6)   NOT NULL,
  updated_at        DATETIME(6)   NOT NULL
);

CREATE TABLE account_freezes (
  id            BIGINT AUTO_INCREMENT PRIMARY KEY,
  account_id    BIGINT       NOT NULL,
  type          VARCHAR(20)  NOT NULL,   -- MANUAL | FRAUD | NEGATIVE_BALANCE
  reason        VARCHAR(500) NOT NULL,
  external_ref  VARCHAR(64)  NULL,       -- fraud alert id
  created_by    BIGINT       NULL,
  created_at    DATETIME(6)  NOT NULL,
  released_at   DATETIME(6)  NULL,
  released_by   BIGINT       NULL,
  release_note  VARCHAR(500) NULL,
  UNIQUE KEY uk_freeze_ext (type, external_ref),
  INDEX idx_freeze_account (account_id, released_at)
);

CREATE TABLE daily_balances (
  account_id       BIGINT        NOT NULL,
  balance_date     DATE          NOT NULL,
  closing_balance  DECIMAL(19,2) NOT NULL,
  PRIMARY KEY (account_id, balance_date)
);

CREATE TABLE idempotency_records (
  id               BIGINT AUTO_INCREMENT PRIMARY KEY,
  scope            VARCHAR(60) NOT NULL,
  idem_key         VARCHAR(64) NOT NULL,
  request_hash     CHAR(64)    NOT NULL,
  response_status  INT         NOT NULL,
  response_body    MEDIUMTEXT  NOT NULL,   -- exact text (V5): a JSON column turned 300.00 into 300.0
  created_at       DATETIME(6) NOT NULL,
  expires_at       DATETIME(6) NOT NULL,
  UNIQUE KEY uk_scope_key (scope, idem_key)
);

CREATE TABLE reconciliation_runs (
  id           BIGINT AUTO_INCREMENT PRIMARY KEY,
  started_at   DATETIME(6) NOT NULL,
  finished_at  DATETIME(6) NULL,
  status       VARCHAR(10) NOT NULL,   -- RUNNING | OK | MISMATCH | ERROR
  details      JSON        NULL
);
-- plus: outbox_events, processed_events, audit_log, shedlock, account_number_seq
-- job indexes (V6): cash_operations (status, created_at), idempotency_records (expires_at),
--                   outbox_events (status, sent_at)

CREATE TABLE monthly_fee_waivers (   -- V7: a waived fee is final (§8.6)
  account_id  BIGINT       NOT NULL,
  fee_month   CHAR(7)      NOT NULL,   -- yyyy-MM
  reason      VARCHAR(40)  NOT NULL,   -- INSUFFICIENT_FUNDS | ACCOUNT_FROZEN
  created_at  DATETIME(6)  NOT NULL,
  PRIMARY KEY (account_id, fee_month)
);
```

### 8.2 Account numbers

`bank (3) + branch (3) + sequence (16, zero-padded) + check key (2)` = 24 digits.
Check key = `97 − (first 22 digits as BigInteger mod 97)`. The sequence comes from a table, so numbers never repeat.
The lookup answers `400` for a number that isn't valid for this bank (format, check key or bank/branch prefix): that's a typo, and the check key exists to catch it. A valid number that isn't an ACTIVE account (missing or CLOSED) gets `404`.

### 8.3 Endpoints

**Products**

| Method | Path | Access |
|---|---|---|
| GET | `/api/products` | Public: active products |
| POST / PUT | `/api/products` · `/api/products/{id}` | ADMIN |
| PUT | `/api/products/{id}/deactivate` | ADMIN |
| GET | `/api/products?includeInactive=true` | ADMIN: inactive products too (task 7B.13; without the flag, nothing changes: active ones only, for the admin too). Without a login 401, another role 403 |
| PUT | `/api/products/{id}/activate` | ADMIN (task 7B.13): offered again with the fees and limits it had; already active → no change of state |

**Accounts**

| Method | Path | Access | Notes |
|---|---|---|---|
| POST | `/api/accounts` | CUSTOMER | Body `{ productCode }`. Balance starts at 0 (money only comes in through deposits or transfers) |
| POST | `/api/accounts/for-user/{userId}` | EMPLOYEE | Same, for a customer |
| GET | `/api/accounts/my` | CUSTOMER | |
| GET | `/api/accounts/{id}` | Owner, EMPLOYEE, ADMIN | Includes `frozen` and the active freezes (staff only) |
| GET | `/api/accounts/{id}/statement?from&to&page&size` | Owner, staff | Postings with `balanceAfter` |
| GET | `/api/accounts/{id}/statement/export?from&to` | Owner, staff | CSV, oldest first. `from` and `to` required, at most 366 days. Cells starting with `= + - @` get a leading `'` (formula injection) |
| GET | `/api/accounts/{id}/balance-history?days=90` | Owner, staff | Task 7B.6. The balance at the end of each bank day, oldest first, 1–366 days; a day with no posting repeats the day before. Computed from the postings (one grouped query), never stored |
| GET | `/api/accounts/{id}/monthly-summary?months=12` | Owner, staff | Task 7B.7. Per calendar month (Casablanca time): money in, money out, number of postings; 1–24 months, zero-filled |
| GET | `/api/accounts/lookup?number=` | Logged in | `{ accountNumber, ownerDisplayName, currency }` for ACTIVE accounts only. Rate limited |
| POST | `/api/accounts/{id}/freezes` | EMPLOYEE | `{ reason }` → MANUAL freeze |
| POST | `/api/accounts/{id}/freezes/{freezeId}/release` | EMPLOYEE (MANUAL), ADMIN (any) | `{ note }` |
| PUT | `/api/accounts/{id}/limits` | ADMIN | `{ dailyTransferLimit, perTransferLimit, overdraftLimit }` |
| POST | `/api/accounts/{id}/close` | Owner, EMPLOYEE | Rules in 8.4 |
| POST | `/api/accounts/search` | EMPLOYEE, ADMIN | |

**Cash desk** (header `Idempotency-Key`)

| Method | Path | Access |
|---|---|---|
| POST | `/api/cash/deposits` | EMPLOYEE |
| POST | `/api/cash/withdrawals` | EMPLOYEE |
| GET | `/api/cash/operations?status=PENDING_APPROVAL` | EMPLOYEE, ADMIN |
| POST | `/api/cash/operations/{id}/approve` · `/reject` | EMPLOYEE, ADMIN, but **not the requester** |

**Transfers**

| Method | Path | Access | Notes |
|---|---|---|---|
| POST | `/api/transfers` | CUSTOMER | Header `Idempotency-Key` (8–64 chars) |
| GET | `/api/transfers/{id}` | Owner, staff | |
| GET | `/api/transfers/by-reference/{reference}` | Owner, staff | Task 7B.12: the address the transfer notifications carry. Someone else's reference is a 404, like an unknown one |
| GET | `/api/transfers/my?status&from&to&page` | CUSTOMER | |
| POST | `/api/transfers/{id}/cancel` | Owner | Only while ON_HOLD |
| POST | `/api/transfers/search` | EMPLOYEE, ADMIN | |

**Journal and admin**

| Method | Path | Access |
|---|---|---|
| GET | `/api/journal-entries/{id}` | EMPLOYEE, ADMIN |
| POST | `/api/journal-entries/{id}/reverse` | ADMIN, body `{ reason }` (5–500 chars) |
| POST | `/api/admin/reconciliation/run` | ADMIN |
| GET | `/api/admin/reconciliation/runs` | ADMIN |
| GET | `/api/admin/reconciliation/runs/{id}` | ADMIN |
| GET | `/api/admin/stats?days=30` | ADMIN: accounts per product and status, transfers per status (count and total), volume of COMPLETED transfers per bank day (by `completed_at`, zero-filled, 1–366 days) |

**Balance history** (task 7B.6, `statement/BalanceHistoryService`):
- `{ accountId, currency, days: [{ date, balance }] }`, oldest first, ending today (today's value is the balance now). The list starts on the day the account was opened when that is inside the window: there is no balance before an account exists. `days` 1–366, default 90, else 400.
- A day's value is the `balance_after` of its last posting, in the statement's order (`created_at`, then `id`), so the chart and the statement always agree; a day with no posting repeats the day before; the first days take the last posting before the window, or 0.00.
- Bank days without `CONVERT_TZ` (empty time-zone tables on a fresh MySQL; Java's zone data is the one kept up to date): SQL groups by **UTC hour**, and Java puts each hour into its Casablanca day. Casablanca is always a whole number of hours from UTC, so an hour never straddles two bank days (same trick as the admin stats).
- One statement: the window's postings grouped by UTC hour on the index alone (`idx_account_time` also holds the id: a covering scan, no table row read), then only each hour's last posting read in full. On demo account 810 (15,513 postings in the window, the worst case: all of them): about 50 ms in MySQL. A first version with `ROW_NUMBER()` gave the same answer in about 230 ms, because it read all 15,513 rows to get their `balance_after`.

**Monthly summary** (task 7B.7, `statement/MonthlySummaryService`):
- `{ accountId, currency, months: [{ month: "2026-12", moneyIn, moneyOut, postings }] }`, oldest first, ending with the current month, every month listed (zeros when nothing happened, also before the account was opened: no money moved then). `months` 1–24, default 12, else 400.
- Money in = the month's credits, money out = its debits (a customer account is money the bank owes, so a credit raises it, §4). A reversal is more postings in the other direction, so it counts in the month it was made, exactly as on the statement.
- Months in Casablanca time without `CONVERT_TZ`: Java computes each month's first instant in the bank's zone and passes them as parameters; SQL gives each posting its month number with `CASE WHEN created_at < ? THEN 0 WHEN created_at < ? THEN 1 … END` and `GROUP BY` adds each month up (at most 24 rows). Only month numbers are written into the SQL text; every value is a `?`.
- On demo account 810 (15,513 postings, all in one month): about 140 ms in MySQL. Unlike the balance history, every posting must be read in full (its amount and direction are not in the index). Adding them to `idx_account_time` would make it index-only but slow down every posting written, the bank's busiest path; not worth it for a dashboard.

### 8.4 Business rules

**Opening an account**
- Calls `auth /internal/users/{id}/summary`. The user must be ACTIVE and KYC VERIFIED. If auth is down or its answer is unusable → `503` (fail closed); unknown user → `404`.
- The call happens **before** the database transaction, so no connection is held during a network call. Timeouts: 500 ms to connect, 2 s to answer. Circuit breaker: opens for 10 s when half of the last 10 calls failed (at least 5 calls); a `404` is not a failure.
- Phases 1–2 used a stub that answered ACTIVE + VERIFIED. Since task 3.11 it exists only in the test code.
- The product must be active, and the user must be below `max_accounts_per_user` for it.
- Limits and overdraft are **copied from the product** at opening. Fee and interest rate are **read from the product** when the monthly job runs (documented choice).
- `owner_display_name` is stored as a masked snapshot.

**Customer debits** (withdrawal, outgoing transfer, fee)
- Account ACTIVE, not frozen, and `balance − amount ≥ −overdraft_limit`.

**Credits**
- Account ACTIVE (frozen accounts can receive money). Credits to CLOSED accounts are rejected.

**Cash desk**
- Amount > 0, at most 2 decimals, at most 1,000,000.
- **Four-eyes rule**: amounts ≥ 50,000 create a `PENDING_APPROVAL` operation. A **different** employee or an admin approves it, and only then is it posted. Creating it publishes `cash.approval-requested`, so the other employees are told (§10). Pending operations expire after 24 h: the cash approval expiry job marks them EXPIRED, and an approve or reject that comes after 24 h but before the job has run is refused too (`409 INVALID_STATE`), so the 24 h rule never depends on when the job last ran.

**Reversals (ADMIN)**
- Allowed on DEPOSIT, WITHDRAWAL, TRANSFER (the whole entry, both sides) and FEE entries. Not on a REVERSAL, and not twice (unique `reverses_entry_id`).
- A reversal **always applies** (freezes and overdraft don't stop it), because corrections must be possible. If an account ends up below `−overdraft_limit`, a `NEGATIVE_BALANCE` freeze is added automatically.
- Exception: a reversal that touches a **CLOSED** account is refused (`422 ACCOUNT_CLOSED`, the same status the code has everywhere else; one code, one status). Accounts can only be closed at balance 0, so this is rare. It's listed under Known limitations.
- The reversal entry: type and source `REVERSAL`, `source_ref` = the original entry's reference, `reverses_entry_id` = its id, `created_by` = the admin. Its description holds the reason (cut to 255 characters); the full reason is in the audit log.
- The business row (transfer, cash operation) keeps its status: the reversal is a correction in the books, visible on both statements.

**Closing**
- Balance exactly 0, no ON_HOLD transfers, no PENDING_APPROVAL cash operations. The status becomes CLOSED. Nothing is deleted.
- "No ON_HOLD transfers" counts **both directions**: a held transfer into the account would fail on release (credits to CLOSED are refused). Each refusal is `409 INVALID_STATE` with a message saying why. The account row is locked first, so a transfer posting at the same moment finishes before the balance is checked.

**Changing limits**
- Lowering `overdraft_limit` below the current negative balance is allowed. Further debits are simply rejected until the balance recovers.

### 8.5 Transfer flow

```
POST /api/transfers  { fromAccountId, toAccountNumber, amount, description }
```

1. **Validate** the request: amount > 0, at most 2 decimals, description ≤ 140 chars.
2. **Idempotency lookup** (scope `transfer:{userId}`). If found → return the stored response, or 409 if the body hash differs.
3. **Read-only checks** in their own read-only transaction (no locks yet): the source belongs to the user and is ACTIVE; the destination exists and is ACTIVE; they are different accounts with the same currency; amount ≤ `per_transfer_limit`.
   - Failures: source missing or not the user's → `404`; source CLOSED → `422 ACCOUNT_CLOSED`; destination missing **or CLOSED** → `404` (same answer as the lookup, so closed numbers can't be probed); `400 SAME_ACCOUNT`; `400 CURRENCY_MISMATCH`; `422 PER_TRANSFER_LIMIT_EXCEEDED`.
4. Generate the transfer `reference` (UUID).
5. **Fraud pre-check** (HTTP interface client, 800 ms timeout, circuit breaker, **no retry**). This happens **outside** the database transaction, so no locks are held during a network call.
   - Task 5.7: 800 ms to answer, plus at most 200 ms to connect. No retry: the customer is waiting, a retry would double the wait, and a hold is checked again later by the recheck job. Anything but a clear answer (timeout, error status, unreadable body, score outside 0–100) counts as "unavailable". The breaker opens after half of the last 10 calls failed (at least 5 calls); while open, the answer is "unavailable" at once instead of 800 ms later.
   - `ALLOW` → continue.
   - `REVIEW` → save the transfer as `ON_HOLD (FRAUD_REVIEW)`, return **202**.
   - `BLOCK` → save it as `REJECTED`, return **422 TRANSFER_REJECTED**.
   - Fraud unavailable → amount < 2,000: continue with `fraudDecision = UNCHECKED`. Amount ≥ 2,000: `ON_HOLD (FRAUD_UNAVAILABLE)`, return **202**.
   - Every ON_HOLD or REJECTED save is one transaction that also writes its outbox event (`transfer.held` / `transfer.rejected`) and its idempotency record (§5.1).
6. **One database transaction** (`READ COMMITTED`, see §5.2):
   1. **First statement**: lock both accounts (`FOR UPDATE`, ascending id order).
   2. Re-check status and freezes, now under the lock.
   3. Daily limit: Σ today's COMPLETED + ON_HOLD transfers from this account (excluding this one) + amount ≤ `daily_transfer_limit`.
   4. Post the entry (debit source, credit destination). Overdraft rules apply.
   5. Insert the transfer (`COMPLETED`), the outbox event `transfer.completed` and the idempotency record.
   6. Commit → **201**.
7. Business failure in step 6 (insufficient funds, limit, frozen) → roll back, then in a new transaction save the transfer as `FAILED` with `failure_code`, plus the outbox event `transfer.failed` and the idempotency record → **422**.


**Optimistic mode (task 6.7, a Phase 6 experiment)**

The setting `banking.transfer.locking` (`TRANSFER_LOCKING`): `pessimistic` (default, steps 6–7 above) or `optimistic`. Both ways stay in the code and are tested; the measurement (6.7.5) decides the default.

*What changes, and only there.* Only **step 6 of a new transfer** (`POST /api/transfers`). Cash operations, reversals, fee and interest jobs, released or re-checked holds, freezes and the step-7 saves keep their `FOR UPDATE` / `FOR SHARE` in both modes. Step 6 is the one place where trying again is safe and cheap: the fraud call is already done and nothing outside the database has happened yet. Mixing the two ways is safe: a pessimistic transaction that changes an account changes its version too, so an optimistic one that read the account before notices.

*Which reads lose `FOR UPDATE`.*
- 6.1 reads both accounts with a **plain** `SELECT` (READ COMMITTED: the latest committed row, without waiting for anyone).
- `PostingService` gets a second entry point that takes the accounts **already loaded** by the transfer: no lock query and **no refresh**. The version read in 6.1 is what protects every check made after it (status, freezes, daily limit, overdraft). A refresh would quietly load a newer version and hide a change made in between.

*What protects the balance.* Each account has `@Version`. Hibernate writes `UPDATE ledger_accounts SET balance = ?, version = version + 1 ... WHERE id = ? AND version = ?`. If another transaction changed the account after our read, no row matches: Spring throws `OptimisticLockingFailureException` and the **whole** transaction rolls back (entry, postings, transfer row, outbox event, idempotency record). A transfer changes both accounts (debit and credit), so both versions are checked.

*Order of writes.* In optimistic mode `PostingService` updates the accounts (ascending id) and flushes **before** it inserts the entry and postings.
- **Why first:** inserting a posting takes a shared lock on its account (foreign key, §5.2). Two transactions that both hold that shared lock and then both update the account deadlock every time.
- **With the update first:** the second transaction's `UPDATE` waits for the first one's row lock, then finds the version changed: a clean collision instead of a deadlock.
- **Ascending id:** so that A→B and B→A don't deadlock either (the ledger sets `hibernate.order_updates`, so every flush sends its UPDATEs in primary-key order).
- **What "optimistic" means in InnoDB:** an `UPDATE` always locks its row. Optimistic mode changes *how long*: from the update to the commit, not from the first statement. And a loser doesn't wait and carry on: it starts again.
- A deadlock can still happen in rare mixes with the pessimistic paths. MySQL then rolls one transaction back (error 1213), and that is retried like a collision.

*Daily limit.* The sum is still read after 6.1. Two parallel transfers from the same account both update that account, so only one version check passes. The loser's next try sees the winner's transfer in its sum: the limit holds. A hold saved at the same moment can be missed by the sum, exactly as in pessimistic mode: a hold is checked against the limit again when it is released (held transfers, below).

*Overdraft.* Computed from the balance read in 6.1. The version check guarantees that balance was still the real one at commit.

*Freezes (changes in both modes).* Placing or releasing a freeze inserts or updates an `account_freezes` row but doesn't change the account row, so its version would stay the same. A transfer that read "no freeze" could then commit its debit just after a fraud freeze committed. So every freeze change **forces a version increment** on the account: `AccountFreezeService` locks with `PESSIMISTIC_FORCE_INCREMENT` instead of `PESSIMISTIC_WRITE`. Closing an account and changing limits already update the row.

*Retry.*
- **Where:** in `TransferService`, around the call to step 6, **outside** the transaction. A transaction that lost is rolled back and can't continue, so each try is a new transaction.
- **What is retried:** step 6 only, with the same reference, fraud answer and idempotency key. Validation, the read-only checks and the fraud call are not repeated.
- **Retried on:** Spring's `ConcurrencyFailureException` family, meaning a version collision (`OptimisticLockingFailureException`) or a deadlock or lock timeout (`PessimisticLockingFailureException`).
- **Not retried:** business failures (insufficient funds, limit, frozen) still go to step 7 at once, and an idempotency race is still a replay.
- **Tries and pause:** at most **5 tries** in all (`banking.transfer.optimistic.max-attempts`). Before try *n*, a random pause between 0 and 10 ms × 2^(n−2) (`banking.transfer.optimistic.backoff`, 10 ms): at most 10, 20, 40, 80 ms, so under 150 ms in all.
- **Why random:** two transfers that collided would otherwise retry at the same moment and collide again.
- **Why small:** step 6 takes a few milliseconds, so a long pause only adds waiting.

*When all tries lose:* **`409 ACCOUNT_BUSY`** ("the account was busy, try again"). No money moved, no transfer row, no event. Like a 503 it is **not** stored as the idempotency answer, so the same `Idempotency-Key` can be used again. A retry by the client is a new request with a new reference, so fraud-service keeps the first check without a transfer; that is harmless. Not 503: nothing is down, only this account is busy.

*Metrics.*
- `lock.wait{where=transfer}` gets a `mode` tag. In optimistic mode it times the plain read, so it should be near zero: the waiting moves to the `UPDATE`.
- New counter `transfer.collisions{result=retried|gave_up}`.
- `transfer.duration` includes the retries.

*What we expected, and what 6.7.5 measured* (`docs/results/optimistic-locking.md`). We expected about the same on random transfers and worse on the hot accounts. Measured: worse on both. Hot accounts −37% (76 vs 120 answers/s), p99 15.7 s, 8.9% gave up with 409; random −14%. InnoDB still locks the row at the `UPDATE`, so transfers queue anyway, and the losers then redo their work. Some transfers passed the gateway's 10 s timeout after several tries: the customer got a 504 for money that had moved. **The default stays `pessimistic`**; optimistic stays as a tested option.

**Held transfers**
- `fraud.alert.resolved` with `FALSE_POSITIVE` → run step 6 for the held transfer (it may still FAIL).
- `CONFIRMED_FRAUD` → `REJECTED`.
- Task 5.8 details:
  - FALSE_POSITIVE is steps 6 and 7 again: one transaction releases the alert's freeze and runs step 6. On a business failure (insufficient funds, another freeze, closed account, limit) it rolls back, and a **new** transaction releases the freeze and saves `FAILED` with the code (`transfer.failed`). Both start with `REQUIRES_NEW`, because the consumer's own transaction is already open: a failed posting marks its transaction "rollback only", and the consumer's must still commit.
  - Lock order: the transfer row (`FOR UPDATE`), then both accounts, ascending id. Nothing locks an account and then a transfer row, so this can't deadlock with step 6.
  - Daily limit for a released hold: the business day the transfer was **created**, excluding the transfer itself. That is the day its amount has counted toward since it was held; counting it again would refuse it for its own amount.
  - Only an `ON_HOLD` transfer whose 48 h aren't over changes. Already cancelled, expired, rejected (a BLOCK) or unknown → only the freeze is handled, the transfer stays as it is. A hold whose 48 h are over is left to the expiry job.
  - Idempotent twice over: `processed_events` skips a redelivered event, and the row lock plus the `ON_HOLD` check make a second run find nothing to do. That matters because the `REQUIRES_NEW` transactions commit before the consumer's.
- A job retries the fraud check every minute for `FRAUD_UNAVAILABLE` holds.
- Task 5.9, the recheck details:
  - It asks again with the **same** reference and details. fraud-service keeps one check per transfer, so if the first answer only came too late, the same answer comes back now, and no second alert is made (§9).
  - The call is made outside any database transaction (like step 5). Then one transaction locks the transfer row and checks again that it is still `ON_HOLD (FRAUD_UNAVAILABLE)` and inside its 48 h: the customer may have cancelled it, or a fraud event changed it, during the call.
  - `ALLOW` → step 6 for the held transfer (same lock order and daily-limit rule as a released hold, above). A business failure → step 7: a new transaction saves `FAILED` with the code. `fraud_decision` and `fraud_score` become the real answer, so `transfer.completed` says `ALLOW`, not `UNCHECKED`.
  - `REVIEW` → stays `ON_HOLD`, reason becomes `FRAUD_REVIEW`; staff decide through the alert. Same 48 h, counted from the transfer. No event: the status didn't change and the customer was already told it is held.
  - `BLOCK` → `REJECTED` + `transfer.rejected`.
  - Still unavailable → nothing changes, and the run **stops** there: while fraud-service is down, every further call would only wait 800 ms. The next run tries again. A hold that is never checked expires after 48 h.
  - At most 50 holds per run, oldest first.
- Holds expire after 48 h → `EXPIRED`. The customer can cancel a hold.
- Every status change publishes an event, so the customer gets notified.

### 8.6 Scheduled jobs

| Job | When | What |
|---|---|---|
| Daily balance snapshot | Every day 00:05 | For each customer account, yesterday's closing balance = `balance_after` of the **last posting before midnight** (Casablanca time, ordered by `created_at, id`), or the previous snapshot if there was no posting. Never the current balance, which may already include postings made after midnight. Missing days are backfilled the same way |
| Monthly fee | 1st of month 02:00 | Post FEE (`source_ref = {accountId}:{yyyy-MM}`). If the account can't afford it, the fee is **waived** and logged |
| Monthly interest | 1st of month 02:30 | Interest = Σ(positive daily closing balance × rate / 100 / 365) over the month, rounded HALF_EVEN to 2 decimals. Posted only if > 0 |
| Hold expiry | Every 5 min | ON_HOLD past `hold_expires_at` → EXPIRED, publishes `transfer.failed` with code `EXPIRED` |
| Cash approval expiry | Every 5 min | PENDING_APPROVAL older than 24 h → EXPIRED (no money ever moved, so no event) |
| Fraud recheck | Every minute | Holds with reason `FRAUD_UNAVAILABLE` whose 48 h aren't over: ask fraud-service again (§8.5 "Held transfers") |
| Reconciliation | Every day 03:00 + on demand | See 8.7 |
| Cleanup | Every day 04:00 | Expired idempotency records, sent outbox rows older than 7 days |

**Daily balance snapshot, the details** (`DailyBalanceSnapshotJob`):
- Days are bank days (Africa/Casablanca). A day's end is the next local midnight, as an instant; postings are compared by `created_at` (UTC), so the time zone is applied exactly once.
- For each customer account, the job fills every missing day from the day after its last snapshot (or its **opening day**, if it has none) up to **yesterday**. Today is never written: it isn't over.
- The value carried into the first missing day is the last snapshot, or else the `balance_after` of the last posting before that day, or else 0. Then each day ends with the `balance_after` of its last posting (`created_at, id`), or keeps the carried value if it had none.
- A closed account gets snapshots up to its closing day, then no more.
- It runs at **00:05**, not 00:00: a posting stamped 23:59:59.999 may still be committing at midnight; five minutes later it's in.
- One transaction per account. Rows are inserted with `ON DUPLICATE KEY UPDATE` that changes nothing, so a run that overlaps another (ShedLock should prevent it) still can't fail or change a stored day. Running it twice adds nothing.

**Monthly fee and interest, the details** (`MonthlyFeeJob`, `MonthlyInterestJob`):
- Both run on the 1st and handle **the month that just ended** (`source_ref = {accountId}:{yyyy-MM}` of that month). They cover ACTIVE customer accounts opened before the end of that month whose product has a fee (or a rate) above 0, read from the product at run time (§8.3).
- **Fee**: posted through `PostingService` (debit customer, credit `FEE_INCOME_MAD`, type FEE, source MONTHLY_FEE). "Can't afford it" is whatever PostingService refuses: `INSUFFICIENT_FUNDS` (beyond the overdraft limit) or `ACCOUNT_FROZEN` (a freeze blocks debits). Then the fee is **waived**: logged, and a row is written in `monthly_fee_waivers (account_id, fee_month, reason, created_at)`, primary key `(account_id, fee_month)`. A waiver is final, so a re-run later in the month can't charge it after all. The job skips an account that already has the FEE entry or a waiver for that month.
- **Interest**: first runs the daily balance snapshot (idempotent), so it never depends on last night's run. Then `InterestCalculator` on that month's closing balances (positive days only, rounded once, HALF_EVEN). Posted only if > 0 (debit `INTEREST_EXPENSE_MAD`, credit customer, type INTEREST, source MONTHLY_INTEREST). A closed account gets nothing for its last month (it must be at 0 to close).
- One account per transaction. A re-run skips accounts already done, and the unique `(source, source_ref)` still stops a double posting if two runs ever overlap.

### 8.7 Reconciliation (the proof)

It never fixes anything. It only reports.

1. **Every entry is balanced**:
   ```sql
   SELECT entry_id FROM postings
   GROUP BY entry_id
   HAVING SUM(CASE WHEN direction='DEBIT' THEN amount ELSE 0 END)
       <> SUM(CASE WHEN direction='CREDIT' THEN amount ELSE 0 END);
   ```
2. **Every customer account's cached balance matches its postings** (credits − debits), and its last posting's `balance_after` equals the cached balance. System-account balances are always computed from postings, so there is nothing cached to compare.
3. **Trial balance** per currency: debit-normal total = credit-normal total.
4. Result stored in `reconciliation_runs`. A mismatch publishes `reconciliation.failed`, and admins get notified.

How it runs (`ReconciliationService`):
- It runs **every day at 03:00** (`ScheduledJobs.reconcileDaily`, under ShedLock), after the night's snapshot and the 1st-of-month fee and interest postings, and **on demand** through the admin endpoint.
- **On demand it answers at once** (task 6.11). The checks read every posting, so a run takes longer as the ledger grows (21 s in task 6.5, 31 s in 6.7.5), past the gateway's 10 s timeout. `POST /api/admin/reconciliation/run` inserts the RUNNING row, starts the checks on a background thread, and answers **202** with that row. The admin then reads `GET /api/admin/reconciliation/runs/{id}` until the status is OK, MISMATCH or ERROR. **One run at a time** per ledger instance: a POST while a run is going answers 202 with *that* run instead of starting a second full scan. An error in the background ends as ERROR in the row (and in the log); nobody is waiting for an exception. The daily job still runs the checks directly, on its own scheduler thread.
- The row is inserted as `RUNNING` and committed first, so a run that dies leaves a trace. If the checks throw, the row becomes `ERROR` with the error text (no `reconciliation.failed`: an error is not a mismatch).
- The three checks run in **one read-only REPEATABLE READ transaction**, so they all see the same snapshot: a transfer committing halfway can't look like a mismatch. (Money transactions stay READ COMMITTED, §5.2; here nothing is written, so the frozen view is exactly what we want.)
- The result and the `reconciliation.failed` outbox event are saved in the same transaction.
- `details` holds the counts, up to 100 listed problems per check, and the trial balance per currency. Amounts are stored as **strings**, because the JSON column rewrites numbers (300.00 → 300.0).

### 8.8 Events produced
`account.opened`, `account.frozen`, `account.unfrozen`, `account.closed`, `cash.completed`, `cash.approval-requested` (an operation is waiting for a second person, §8 Cash desk), `transfer.completed`, `transfer.held`, `transfer.rejected`, `transfer.failed` (also used for EXPIRED and CANCELLED, with a `code`), `reconciliation.failed`

### 8.9 Events consumed
`fraud.alert.raised` (CRITICAL → add a FRAUD freeze, idempotent by alert id), `fraud.alert.resolved` (FALSE_POSITIVE: release that alert's freeze, then execute the held transfer; CONFIRMED_FRAUD: reject the held transfer and keep the freeze). Read from `ledger.events` by consumer `ledger-service` (task 5.8). Other severities of `fraud.alert.raised` change nothing.

---

## 9. Fraud Service (8083, fraud_db)

### Data model

- **fraud_rules**: id, code (unique), name, type, parameters JSON, weight (1–100), enabled, version, timestamps. `type` picks the Java class that evaluates the rule (one per row of the table below), so two rules can share a type with different parameters. Amounts in `parameters` are JSON **strings** (`"20000.00"`): the JSON type stores numbers as floating point, and a threshold must stay exact.
- **check_requests**: every pre-check received, and every asynchronous review of an UNCHECKED transfer (task 5.10): transfer_reference (unique), user_id, from_account_id, to_account_id, amount, decision, score, triggered_rules (JSON array), created_at. Indexed on `(from_account_id, created_at)`
- **transfer_outcomes**: from ledger events: transfer_reference (unique: a transfer ends once), from/to account, amount, status (COMPLETED | FAILED | REJECTED), failure_code (transfer.failed's `code`), occurred_at (the ledger's time, from the envelope). Filled by `FraudEventListener` through `IdempotentConsumer` (task 5.4); a broken event goes to `fraud.events.dlq` after 3 retries.
- **fraud_alerts**: id, reference (UUID), user_id, account_id, transfer_reference, triggered_rules (JSON array of codes), risk_score, severity, decision (REVIEW | BLOCK), status (`OPEN`|`INVESTIGATING`|`CONFIRMED_FRAUD`|`FALSE_POSITIVE`), customer_response, assigned_to, resolution_notes, resolved_at, resolved_by (who decided; task 5.5), version (+1 on every change, sent as the events' `aggregateVersion`), timestamps
- Plus: outbox_events, processed_events. No `shedlock` yet: the outbox publisher doesn't need it (§5.4), and fraud has no other job.
- Queue `fraud.events` (+ `.dlq`), bound to `transfer.completed`, `transfer.failed`, `transfer.rejected`.

### Rules (seeded)

| Code | Condition | Weight | Data source |
|---|---|---|---|
| HIGH_AMOUNT | amount ≥ 20,000 | 40 | Request |
| VELOCITY | more than 5 pre-checks from the same account in 10 min | 50 | `check_requests` (written synchronously, so it's never stale) |
| NEW_DESTINATION | no COMPLETED transfer from→to before, and amount ≥ 3,000 | 30 | `transfer_outcomes` |
| NIGHT_ACTIVITY | 00:00–05:00 Casablanca time and amount ≥ 2,000 | 20 | Request |
| REPEATED_FAILURES | 3 or more FAILED/REJECTED in the last hour, from the same account. A customer cancelling their own held transfer (status CANCELLED, received here as `transfer.failed` with code `CANCELLED`) doesn't count: their choice, not a refusal. `EXPIRED` holds do count | 30 | `transfer_outcomes` |

Parameters as seeded (`fraud_rules.parameters`): HIGH_AMOUNT `minAmount`; VELOCITY `maxChecks`, `windowMinutes`; NEW_DESTINATION `minAmount`; NIGHT_ACTIVITY `startHour`, `endHour`, `timeZone`, `minAmount`; REPEATED_FAILURES `minFailures`, `windowMinutes`. How they are read (task 5.2):
- VELOCITY: the current check isn't saved yet when the rules run, so it fires when `maxChecks` earlier checks are found (this one is then the 6th: "more than 5").
- Time windows include their start: a check exactly 10 minutes old still counts. The night window includes `startHour` and excludes `endHour` (00:00–04:59:59) and may cross midnight (22 → 5).
- Each rule is a record implementing the sealed interface `FraudRule`; rules read the past through a `FraudHistory` interface, so unit tests need no database.
- A row whose parameters can't be read is skipped (and logged as an error); the other rules keep working.

**Score** = sum of weights, capped at 100.

| Score | Decision | Severity |
|---|---|---|
| < 50 | ALLOW | — (no alert) |
| 50–64 | REVIEW | MEDIUM |
| 65–79 | REVIEW | HIGH |
| ≥ 80 | BLOCK | CRITICAL |

Rules are cached for 60 seconds and the cache is cleared on any rule change, **after** the change is committed (cleared before, a check could reload the old row and keep it for a minute). A load that overlaps a change is used for that one check but not kept (task 5.6).

### Endpoints

| Method | Path | Access |
|---|---|---|
| POST | `/internal/fraud/check` | Service key (ledger) |
| GET | `/api/fraud/alerts?status&severity&page` | EMPLOYEE, ADMIN |
| GET | `/api/fraud/alerts/{id}` | EMPLOYEE, ADMIN |
| GET | `/api/fraud/alerts/my` | CUSTOMER |
| PUT | `/api/fraud/alerts/{id}/assign` | ADMIN |
| PUT | `/api/fraud/alerts/{id}/resolve` | EMPLOYEE, ADMIN: `{ status: CONFIRMED_FRAUD \| FALSE_POSITIVE, notes }` |
| PUT | `/api/fraud/alerts/{id}/customer-response` | CUSTOMER, once: `{ response: CONFIRMED_BY_CUSTOMER \| DENIED_BY_CUSTOMER }` |
| GET / POST / PUT | `/api/fraud/rules` … `/enable` `/disable` | ADMIN |
| GET | `/api/fraud/stats` | ADMIN |

Rules API and stats details (task 5.6):
- `GET /api/fraud/rules` lists all rules, disabled ones too; `GET /{id}` one. `POST` creates `{ code, name, type, parameters, weight, enabled? }` → `201`. A taken code is `409 DUPLICATE`.
- `PUT /{id}` changes `{ name, parameters, weight, version }`. `code` and `type` never change: alerts and checks store rule codes, and a code must keep meaning the same rule. `version` is the one the admin read: if someone changed the rule since, it's `409 CONFLICT` (reload and try again) instead of silently overwriting their change.
- `PUT /{id}/enable`, `/disable`: idempotent. Enabling checks the stored parameters first (a row edited by hand may be broken).
- No `DELETE`: old alerts and checks still name the rule. Disable it instead.
- Parameters and weight are checked by the same code that loads rules (`FraudRules`): a bad one is `400` with the field, e.g. `parameters.minAmount`. Every change adds 1 to `version`.
- `GET /api/fraud/stats`, over all time: alert counts by severity and by status (every value present, 0 if none), `falsePositiveRate` = FALSE_POSITIVE ÷ resolved alerts (4 decimals, `null` while none is resolved), and the 5 rules that fired most often across all pre-checks (`check_requests.triggered_rules`, ALLOW answers included).

### Rules of the workflow
- The pre-check must answer in under 300 ms (the caller times out at 800 ms).
- `POST /internal/fraud/check` takes `transferReference, userId, fromAccountId, toAccountId, amount` and answers `decision, score, triggeredRules`. The rules run first, then the `check_requests` row, the alert and its event are saved in **one** transaction, stamped with the same instant the rules judged.
- **One check per transfer.** `check_requests.transfer_reference` is unique and keeps the rules that fired. Asked again (the ledger's recheck job, §8.5, when the first answer came too late), fraud returns the first answer and creates nothing new: no second alert, no second freeze, no extra VELOCITY count. Two copies at the same moment: the unique key lets one insert, the other returns its answer. The same reference with other details is `409 CONFLICT`.
- Alerts are created for REVIEW and BLOCK.
- CRITICAL alerts publish `fraud.alert.raised` → ledger adds a FRAUD freeze.
- `DENIED_BY_CUSTOMER` raises the alert to CRITICAL (and freezes the account).
- Resolving publishes `fraud.alert.resolved` with the outcome and transfer reference.
- Alert API details (task 5.5):
  - Status moves OPEN → INVESTIGATING (assign) → CONFIRMED_FRAUD | FALSE_POSITIVE (resolve; straight from OPEN is allowed). A resolved alert is final: assign, resolve and customer response on it are `409 CONFLICT`. Resolving needs notes and records who (`resolved_by`) and when.
  - Assigning publishes `fraud.alert.assigned` (notification tells the assignee).
  - The customer answers once: a second answer is `409`, even the same one. CONFIRMED_BY_CUSTOMER changes nothing else; staff still resolve. DENIED_BY_CUSTOMER sets CRITICAL and publishes `fraud.alert.raised` only if the alert wasn't CRITICAL already (that one sent it at the pre-check).
  - Someone else's alert answers `404`, like one that doesn't exist, so alert ids can't be probed. The customer view leaves out the score, the rules that fired and staff notes: a fraudster using the account would learn what to avoid.
  - Every change first locks the row (`SELECT … FOR UPDATE`), so an employee resolving and the customer answering at the same moment run one after the other, and the second sees the first's result. The change and its event are saved in one transaction.
- On `transfer.completed` with `fraudDecision = UNCHECKED`, the rules run again after the fact and may raise an alert (asynchronous review).
- Asynchronous review details (task 5.10):
  - It runs in the same consumer transaction as the `transfer_outcomes` row, and **before** that insert: otherwise NEW_DESTINATION would see this very transfer and never fire.
  - The rules judge the moment of the transfer (the envelope's `occurredAt`), not the moment the event is read: a transfer at 01:00 is a night transfer even if RabbitMQ was down until 08:00. History windows have no upper end, so a late event can also count activity that came after it; accepted.
  - One check per transfer still holds. A reference already in `check_requests` (the pre-check answered, just too late for the ledger) is not judged again. Otherwise the review saves its own `check_requests` row, stamped with `occurredAt`. So a burst of small transfers while fraud was down counts for VELOCITY as each one is reviewed. A late pre-check and the review racing on the same reference: the unique key lets one win; the other's transaction fails, the event is retried, and the retry finds the row and stops.
  - An alert is raised as at the pre-check (REVIEW and BLOCK, same severities). The money has already moved, so the alert can't stop this transfer; a CRITICAL one still publishes `fraud.alert.raised`, and the ledger freezes the account against the next one. Resolving it later finds the transfer COMPLETED, and the ledger runs or rejects nothing (§8.5).
  - With today's numbers an UNCHECKED transfer is under 2,000 (bigger ones are held, §8.5), so only VELOCITY and REPEATED_FAILURES can fire; the review still runs every enabled rule, since admins can change the amounts.

### Events
Produced: `fraud.alert.raised`, `fraud.alert.resolved`, `fraud.alert.assigned`
Consumed: `transfer.completed`, `transfer.failed`, `transfer.rejected` (→ `transfer_outcomes`)

---

## 10. Notification Service (8084, notification_db)

A pure consumer. It makes **no synchronous calls**. It keeps a local copy of what it needs.

### Data model
- **user_directory**: user_id, email, first_name, language, role, aggregate_version, status, status_version. Fed by `user.*` events (rules below)
- **notifications**: id, user_id, type, title, message, link, in_app, read_at, created_at. `in_app` = shown in the inbox (see preferences below)
- **email_deliveries**: id, notification_id, to_email, status (`PENDING`|`SENT`|`FAILED`), attempts, next_attempt_at, last_error
- **notification_preferences**: user_id + type (unique), in_app, email. Only what a user changed: no row means both channels are on
- **processed_events**, **shedlock** (email and cleanup jobs)

`user_id` has no foreign key to `user_directory`: events from two services can arrive in any order, so a notification may come before its user is known.

**How the user directory follows the `user.*` events.** All of a user's events carry the same counter (the user's `@Version` in auth-service), but each event carries only **some** fields. So one version for the whole row is not enough: if `user.status-changed` v3 arrived before `user.updated` v2, a single version would make us drop v2 and lose a new email. Instead, each group of fields has its own version, and an event only touches its own group:
- `user.registered`, `user.updated` → email, first_name, language, role, applied if newer than `aggregate_version`.
- `user.status-changed` → status, applied if newer than `status_version`.
- `user.kyc-changed`, `user.password-changed` → nothing in the directory (they only make notifications).

Each event is one `INSERT … ON DUPLICATE KEY UPDATE`: a user we don't know yet is created by **any** of these events. A row created by `user.status-changed` has no email or name yet (those columns are nullable), and gets them when the profile event arrives. A version of `-1` means "no event for this group yet".

### Rules
- Every event from the catalogue (§11) maps to a template (Thymeleaf, FR and EN, chosen from `language`).
  - One text template per type and language: `notification-templates/{fr,en}/<TYPE>.txt`. Its first line is the title, the rest is the message. Amounts are formatted in Java for the language (`1 234,50 MAD` / `1,234.50 MAD`), never as a float.
  - The notification is written in the language the user has **when the event is handled**. A user we don't know yet (no row, or no language) gets **French**, the bank's first language. (The demo customers have no `user.*` events: `scripts/backfill-demo-directory.ps1` gives them their row, §17.)
  - Customer notifications (task 4.8), to the event's `userId`:

| Event | Type | Link |
|---|---|---|
| `user.registered` | `WELCOME` | `/profile` |
| `user.updated` | `PROFILE_UPDATED` | `/profile` |
| `user.status-changed` | `USER_STATUS_CHANGED` | `/profile` |
| `user.kyc-changed` | `KYC_UPDATED` | `/profile` |
| `user.password-changed` | `PASSWORD_CHANGED` | `/profile` |
| `account.opened` / `frozen` / `unfrozen` / `closed` | `ACCOUNT_OPENED` / `ACCOUNT_FROZEN` / `ACCOUNT_UNFROZEN` / `ACCOUNT_CLOSED` | `/accounts/{accountId}` |
| `cash.completed` | `CASH_COMPLETED` | `/accounts/{accountId}` |
| `transfer.completed` | `TRANSFER_SENT`, and `TRANSFER_RECEIVED` to `toUserId` (not when both are the same person) | `/transfers/ref/{transferRef}`, `/accounts/{toAccountId}` |
| `transfer.held` / `rejected` / `failed` | `TRANSFER_HELD` / `TRANSFER_REJECTED` / `TRANSFER_FAILED` | `/transfers/ref/{transferRef}` |
| `fraud.alert.raised` / `resolved` | `FRAUD_ALERT` / `FRAUD_ALERT_RESOLVED` | `/alerts/{alertId}` |

  `reconciliation.failed` has no customer: it is a staff notification (task 4.13).
- Security types (`PASSWORD_CHANGED`, `FRAUD_ALERT`, `ACCOUNT_FROZEN`) can't have both channels disabled. `PUT /api/notifications/preferences` refuses it (`400 VALIDATION_FAILED`, the item named), and a `CHECK` in the table refuses it too.
- **Preferences apply when the event is handled**, not later: changing them affects new notifications only.
  - Both channels off → no notification at all.
  - Otherwise the `notifications` row is written (an email in `email_deliveries` points to it, task 4.11), with `in_app` from the preference. The inbox, the unread count and the stream only show `in_app` rows (tasks 4.10, 4.12).
- Preferences API: `GET` lists every type with its channels (both on when there is no row) and whether it is a security type. `PUT` takes `{ "preferences": [ { type, inApp, email } ] }`, changes only the types it lists, and returns the same list as `GET`. Setting both on deletes the row (no row = both on).
- Emails: SMTP (in development GreenMail on this PC, or Mailtrap's sandbox; see §17), **3 tries** in all, then FAILED. The in-app copy always stays (task 4.11).
  - The `email_deliveries` row is written in the event's transaction, to the address in `user_directory`. A user with no address yet (the event came before `user.registered`) gets no email, only the in-app copy.
  - A job (every 10 s, ShedLock `emailDelivery`) sends what is due, 50 at a time: subject = the notification's title, text = its message + `FRONTEND_URL` + its link. Each email is sent **outside** any transaction (a slow mail server must not hold a DB connection), then its result is written in a short transaction of its own.
  - After a failure it waits 1 min, then 4 min; the 3rd failure makes it FAILED, with `last_error`.
  - **Paced:** a pause of `banking.mail.min-interval` between two emails (none by default, 2 s in dev). A mail server may limit how many emails it takes per second (Mailtrap's sandbox does, per 10 s, and refuses the rest).
  - **A server problem is not the email's fault**, and doesn't count as a try (found in task 4.14: Mailtrap refused a burst of 40, and they would have ended FAILED just for being sent too fast). A server problem is: can't connect, an SMTP `4xx` answer (temporary, by the SMTP rules), or an answer saying "too many" (Mailtrap answers `550 5.7.0 Too many emails per second`, though the rules say a limit should be `4xx`). Then the email keeps its tries (only `last_error` is written), the run stops, and the job sends nothing for **1 minute**: one try per minute while the server is down or over its limit, not one per email. The same idea as the outbox (§5.4): an outage must not use up the tries. An email can stay PENDING for as long as the server refuses everyone; a refusal of *this* email (bad address, `5xx`) still counts.
  - At least once: if the service dies between "the server accepted it" and "SENT is written", the email goes out again. A rare duplicate is better than a lost security email.
- Staff notifications (task 4.13). The staff are found in `user_directory` **when the event is handled**: someone who becomes an employee later does not get old ones. A `DISABLED` user gets nothing. Each staff member gets their own row, in their own language, with their own preferences, exactly like a customer notification.

| Event | Type | To | Link |
|---|---|---|---|
| `user.registered` with role `CUSTOMER` | `KYC_TO_REVIEW` | every `EMPLOYEE` | `/back-office/customers/{userId}` |
| `cash.approval-requested` | `CASH_APPROVAL_NEEDED` | every `EMPLOYEE` except `requestedBy` (four-eyes: they can't approve their own) | `/back-office/cash/{operationRef}` |
| `fraud.alert.assigned` | `FRAUD_ALERT_ASSIGNED` | `assignedTo` only | `/back-office/alerts/{alertId}` |
| `reconciliation.failed` | `RECONCILIATION_FAILED` | every `ADMIN` | `/back-office/reconciliation/{runId}` |

  Why EMPLOYEE and not ADMIN for KYC and cash: an admin *may* do that work (§6.3), but it is the employees' daily job; a few admins would otherwise get every signup. Why ADMIN only for reconciliation: only an admin can act on it.
  Staff types are **staff only**: a customer's `GET /preferences` does not list them, and a `PUT` with one is `400 VALIDATION_FAILED`.
- Broadcast (`POST /api/notifications/broadcast`, ADMIN): `{ role?, title, message, link? }`. No `role` = every user. Type `BROADCAST`; the title and message are the admin's own words, the same in every language (no template text). Title 1–200, message 1–1000, `link` optional and must start with `/`. Users and preferences as above (`DISABLED` skipped, both channels off → nothing). Everything is written in **one transaction** and the answer is `{ "recipients": n }`, the number of notifications written. Fine for our size (thousands of users); a real bank would write them in batches, in the background. Not idempotent: sending it twice sends it twice.
- Notifications older than 90 days are deleted nightly: job **03:30 UTC**, ShedLock `notificationCleanup`. Deleted 1,000 rows per transaction, so no transaction holds locks on many rows for long; their `email_deliveries` go with them (`ON DELETE CASCADE`). Read or not, in-app or email-only: all go.

### Endpoints

| Method | Path | Access |
|---|---|---|
| GET | `/api/notifications/my?unreadOnly&type&page` | Logged in |
| GET | `/api/notifications/my/unread-count` | Logged in |
| PUT | `/api/notifications/{id}/read` · `/api/notifications/read-all` | Owner |
| GET / PUT | `/api/notifications/preferences` | Logged in |
| POST | `/api/notifications/stream-ticket` | Logged in → one-time ticket valid 30 s |
| GET | `/api/notifications/stream?ticket=` | No token: the ticket replaces it. SSE |
| POST | `/api/notifications/broadcast` | ADMIN, to everyone or one role (uses `user_directory`) |

Inbox details (task 4.10):
- Only the caller's own `in_app` notifications exist for these endpoints. Someone else's notification, an unknown id, or an email-only one → `404 NOT_FOUND`: the answer never tells whether the id exists.
- `my`: newest first (`created_at`, then `id`), the §12 page shape, `size` 1–100. `unreadOnly` and `type` are optional filters.
- `my/unread-count` → `{ "count": 3 }`.
- `{id}/read` → the notification. Reading it again changes nothing (the first `readAt` stays), so a retry is safe.
- `read-all` → `{ "updated": 5 }`, the number of notifications it marked.

Live stream details (task 4.12):
- Why a ticket: a browser's `EventSource` can't send an `Authorization` header, and a URL ends up in logs and history. So the page first calls `POST /stream-ticket` with its token, and gets `{ ticket, expiresAt }`: 32 random bytes, usable **once**, for **30 s**, only to open a stream. `GET /stream` needs no token, in the gateway and in the service; a missing, unknown, used or expired ticket is `401 UNAUTHORIZED` (the usual JSON body, even though the browser asked for `text/event-stream`).
- Tickets and open streams live **in memory**: we run one instance (§19). With two, tickets would go in a table, and a change would have to reach the instance that holds the stream.
- The stream sends `event: unread-count` / `data: {"count": n}`: once when it opens, then each time the count may have changed (a new `in_app` notification, `{id}/read`, `read-all`). The count is read again from the database **after the commit**: never a count from a transaction that is then rolled back. A user's tabs each get it.
- A `: ping` comment every 25 s finds streams whose browser left. A stream ends after 30 minutes; the page gets a new ticket and opens another one, so an old login can't keep a stream for ever. (The browser's own reconnect reuses the used ticket and gets 401: the page must take a new ticket itself.)

---

## 11. Event Catalogue

Exchange: `banking.events` (topic, durable). Dead-letter exchange: `banking.dlx`.
Each consumer queue retries 3 times with backoff, then goes to its `.dlq`: one try plus 3 retries in the consumer (pauses 1 s, 2 s, 4 s), then the message is rejected without requeue and RabbitMQ dead-letters it (`EventConsumerConfiguration`).

**Who declares what** (shared code: `BankingTopology` in common-web):
- Every service that uses RabbitMQ declares the two exchanges at startup, so none depends on another starting first.
- Each consumer declares **one queue of its own**, named `<service>.events`, its `.dlq`, and one binding per routing key it wants: `ledger.events` (Phase 5 reads it), later `notification.events` and `fraud.events`. auth-service consumes nothing, so it has no queue.
- `banking.dlx` is a **direct** exchange, and a dead message leaves with the name of its `.dlq` as routing key. With the event's own key, one service's failure would also land in the `.dlq` of every other service listening to that event.
- RabbitMQ down at startup → a warning, the service starts anyway (events wait in the outbox, §5.4). For the same reason RabbitMQ is not part of `/actuator/health`.
- An event that no queue is bound to is dropped by RabbitMQ. A new consumer only gets events published after its queue exists.

| Routing key | Producer | Consumers | Payload |
|---|---|---|---|
| `user.registered` | auth | notification | userId, email, firstName, language, role |
| `user.updated` | auth | notification | userId, email, firstName, language, role |
| `user.status-changed` | auth | notification | userId, oldStatus, newStatus |
| `user.kyc-changed` | auth | notification | userId, kycStatus, note |
| `user.password-changed` | auth | notification | userId |
| `account.opened` | ledger | notification | accountId, userId, accountNumber (masked), productCode |
| `account.frozen` / `account.unfrozen` | ledger | notification | accountId, userId, freezeType |
| `account.closed` | ledger | notification | accountId, userId |
| `cash.completed` | ledger | notification | operationRef, accountId, userId, type, amount, currency |
| `cash.approval-requested` | ledger | notification | operationRef, accountId, userId, requestedBy, type, amount, currency |
| `transfer.completed` | ledger | notification, fraud | transferRef, userId, fromAccountId, toAccountId, toUserId, amount, currency, fraudDecision |
| `transfer.held` | ledger | notification | transferRef, userId, holdReason |
| `transfer.rejected` | ledger | notification, fraud | transferRef, userId, fromAccountId, toAccountId, amount, currency |
| `transfer.failed` | ledger | notification, fraud | transferRef, userId, fromAccountId, toAccountId, amount, currency, code |
| `fraud.alert.raised` | fraud | ledger, notification | alertId, userId, accountId, transferRef, severity |
| `fraud.alert.resolved` | fraud | ledger, notification | alertId, userId, accountId, transferRef, outcome |
| `fraud.alert.assigned` | fraud | notification | alertId, assignedTo, severity, transferRef |
| `reconciliation.failed` | ledger | notification | runId, mismatchCount |

---

## 12. API Conventions

- Base path `/api/...`. JSON, camelCase.
- Pagination: `?page=0&size=20&sort=createdAt,desc` → `{ content, page, size, totalElements, totalPages }`.
- Success: the resource itself (no wrapper).
- Every response has the header `X-Correlation-Id`, which also appears in the logs.
- Public references (UUID) are shown to users. Internal ids appear only in staff screens.

### Error body (always the same)

```json
{
  "code": "INSUFFICIENT_FUNDS",
  "message": "Insufficient funds",
  "timestamp": "2026-11-20T10:30:00Z",
  "path": "/api/transfers",
  "correlationId": "4f1c…",
  "errors": [ { "field": "amount", "message": "must be greater than 0" } ]
}
```

### Error codes

| HTTP | Codes |
|---|---|
| 400 | `VALIDATION_FAILED`, `SAME_ACCOUNT`, `CURRENCY_MISMATCH` |
| 401 | `UNAUTHORIZED`, `INVALID_CREDENTIALS`, `TOKEN_EXPIRED` |
| 403 | `FORBIDDEN`, `ACCOUNT_LOCKED`, `KYC_NOT_VERIFIED` |
| 404 | `NOT_FOUND` (also used for other users' resources and unknown paths) |
| 405 | `METHOD_NOT_ALLOWED` |
| 409 | `CONFLICT`, `IDEMPOTENCY_KEY_REUSED`, `ALREADY_REVERSED`, `INVALID_STATE`, `DUPLICATE`, `ACCOUNT_BUSY` (optimistic transfers only, §8.5) |
| 415 | `UNSUPPORTED_MEDIA_TYPE` |
| 422 | `INSUFFICIENT_FUNDS`, `DAILY_LIMIT_EXCEEDED`, `PER_TRANSFER_LIMIT_EXCEEDED`, `ACCOUNT_FROZEN`, `ACCOUNT_CLOSED`, `TRANSFER_REJECTED` |
| 429 | `RATE_LIMITED` |
| 500 | `INTERNAL_ERROR` |
| 503 | `SERVICE_UNAVAILABLE` |

A 500 means **the server** broke, never the client. Client mistakes that Spring detects before our code runs get a 4xx with the same body: unreadable JSON, a wrong type (`?size=abc`, `/transfers/abc`, `"from": "yesterday"` inside the body), a missing parameter or header → `400 VALIDATION_FAILED`, with `errors[]` naming the field whenever there is one (never echoing the bad value); unknown path → `404`; wrong method → `405`; wrong `Content-Type` → `415`.

---

## 13. Testing Strategy

| Level | Tools | Focus |
|---|---|---|
| Unit | JUnit 5, AssertJ, Mockito | Posting rules (balanced, scale, currency), interest calculation, fraud scoring, account-number check key |
| Repository / integration | `@SpringBootTest` on a real MySQL test schema (`ledger_test`…) | Queries, constraints, locking, Flyway migrations |
| Web | MockMvc | Validation, status codes, error body, role access, 404 for other users |
| HTTP clients | WireMock | Timeouts, circuit breaker, fraud fail policy |
| Messaging | Awaitility + RabbitMQ | Outbox → broker → consumer, duplicate delivery ignored |
| Architecture | ArchUnit (optional) | Only `PostingService` updates balances |

### Concurrency tests (the most important ones)

Use `ExecutorService` + `CountDownLatch` to start all threads at the same moment.

1. **No overspend**: account A has 500.00. 100 threads each transfer 10.00 from A to B. Expect exactly 50 COMPLETED, 50 FAILED (`INSUFFICIENT_FUNDS`), A = 0.00, B = +500.00.
2. **Money is conserved**: 20 accounts, 50 threads, 2,000 random transfers in both directions. Expect no deadlock errors, and the sum of all customer balances unchanged.
3. **Idempotency under a race**: 20 threads send the same request with the same key. Expect exactly 1 journal entry and 20 identical responses.
4. **Daily limit under a race**: limit 1,000. 20 parallel transfers of 100. Expect exactly 10 COMPLETED. (This is the test that catches the REPEATABLE READ and stale-entity traps from §5.2.)
5. **No system-account bottleneck**: 50 parallel deposits into 50 different accounts all succeed, none waits on a `CASH_VAULT_MAD` lock, and the vault's computed balance is correct.
6. **After every integration test**: run the reconciliation and assert `OK`.

Target: at least 80% line coverage on ledger domain and service classes (JaCoCo). **Enforced** by `mvn verify` (task 2.12): a JaCoCo `check` fails the build if **any single class** in that group is below 80% of its lines (per class, so a new untested service can't hide behind the average). "Service classes" = every `*Service`, every `jobs/*Job`, and `ReconciliationChecks`; "domain classes" = the list below (`Money` is checked in common-core). The bar is one property in the parent POM, `coverage.line.minimum` (0.80).

**"Domain" classes** (the code has no `domain` package; these are the pure business rules, testable without Spring or a database, target ≥ 90%): `Money` (common-core), `JournalEntryDraft`, `PostingLine`, `PostingDirection`, `JournalEntry`, `Posting`, `LedgerAccount`, `AccountProduct`, `AccountFreeze`, `AccountNumberGenerator` (check key), `InterestCalculator` (§8.6 formula).

### Test isolation
- Before every Spring test class, the test schema is wiped and rebuilt with **Flyway clean + migrate** (a `TestExecutionListener` registered in `META-INF/spring.factories`). Flyway clean is allowed only in the `test` profile, and the listener refuses any schema whose name does not end in `_test`.
- Inside a class, tests either roll back (`@Transactional`) or really commit when the behaviour needs it (a FAILED status saved in its own transaction). Committing tests must not assume the tables are empty: they look up their own rows.
- Test data is made through the real code: account builders put money in with `PostingService` (a balanced deposit or withdrawal entry against `CASH_VAULT_MAD`), never with `UPDATE ... SET balance`.
- RabbitMQ tests use their own **virtual host**, `bank_test` (a separate set of exchanges and queues), so a service running on the same PC never receives a test's events.
- **Role matrix** (`EndpointRoleMatrixTest`): one table lists every `/api` endpoint with its allowed roles; each is called anonymously (401), with each other role (403) and with each allowed role (gets past security). The test fails if an endpoint exists that the table doesn't list. Note: Spring checks `@Valid` bodies **before** `@PreAuthorize`, so a wrong role with a broken body gets 400, not 403.
- **Validation table** (`RequestValidationTest`): one bad input per controller input (body field, query parameter, path variable), each must give `400 VALIDATION_FAILED` with the full error body and the field named.
- **Reconciliation after every test** (test 6): `ReconciliationAfterEachTestListener` (also in `spring.factories`) runs the three checks after each Spring test method, after any `@Transactional` rollback, and fails the test if the books don't balance. A test that corrupts data on purpose must undo it in `finally`.
- JUnit runs classes and methods in a **random order** on every build (`junit-platform.properties`), so a hidden dependency between tests shows up early.

### Continuous integration (task 4.15)
`.github/workflows/ci.yml` runs the **full `mvn verify`** (every test, the coverage gate) on GitHub's machine for every push and every pull request. The same build as on the PC, so "green on GitHub" means the same thing as "green here".
- **The same servers as on the PC**: JDK 17 (Temurin), MySQL 8.4 and RabbitMQ 4.4, as Docker containers: MySQL on the machine's own network (`--network host`), RabbitMQ with its port published. The tests connect to `127.0.0.1` exactly like here, and need no CI-only settings.
- **Schemas and users come from `docs/sql`**, the scripts a developer runs. Then CI adds the same three users for host `127.0.0.1` (same password, same two schemas): on the Linux machine MySQL sees the tests' TCP connection as coming from `127.0.0.1`, not `localhost`, so the scripts' `'user'@'localhost'` accounts don't match it (found on the first runs, even with host-name lookup turned on; on a Windows PC they do match). A step logs in as each user before Maven starts: a setup mistake is one clear error, not hundreds of failed tests. If it fails, it writes the MySQL errors and settings (never a password) as `::error::` lines, which the run's summary page shows without a GitHub login.
- **Passwords are made up for each run** (`openssl rand`), hidden in the log (`::add-mask::`) and never committed. The random passwords the scripts create are replaced with `ALTER USER`, and the scripts' output (which shows them) is not printed.
- RabbitMQ gets the `bank_test` virtual host, as in the README. Its Erlang cookie (the secret the server and its command-line tools share) is passed on the command line, made up for each run: on GitHub's machine the container can't read its own cookie file (`eacces`) and RabbitMQ stops at once; given directly, the file is never read.
- Maven's downloads are cached between runs (`setup-java` cache). A new push cancels the older run of the same branch.
- **If it fails**, the test reports (`target/surefire-reports`) are kept as a downloadable artifact for 14 days.
- The machine's clock is in **UTC**, not Casablanca: a test that only passes in our time zone will show up here (§17, time zone).

---

## 14. Performance & Measurement (Phase 6)

### k6 scenarios (`load-tests/`)

| Scenario | Description |
|---|---|
| `transfers-random.js` | 1,000 seeded accounts, random transfers, ramp up to 200 virtual users |
| `transfers-hot-account.js` | Everyone sends from the same 5 accounts (lock contention) |
| `statements-read.js` | Statement reads with paging |
| `mixed.js` | 70% reads, 30% transfers |

After each run: run the reconciliation and record the results.

How the scripts work (task 6.4, `load-tests/README.md`): they read the demo customers from `load-tests/data/demo-customers.csv`, each user logs in once (again after 8 minutes), a 422 counts as an answer and not a failure, and the gateway runs with `RATE_LIMIT_LOGIN` raised. **The fraud rules VELOCITY and REPEATED_FAILURES are switched off during a run** (by the script's `setup()`, back on in `teardown()`, through the rules API): with them, every transfer after the 5th per account would be held, and accounts frozen, so the tests would measure holds instead of payments. The pre-check still runs on every transfer.

Lessons from the first full runs (task 6.5, details in `docs/results/baseline.md`): **all users log in in `setup()`** before the measured part (a login holds one of auth-service's 10 DB connections during BCrypt, so 8–17 logins/s on this laptop); **the outbox published at most ~100 events/s**, less than the bank makes at full load (fixed in task 6.9: index `(status, id)` and batches of 500 in the ledger), so a backlog remained after a run: **the fraud rules stay off until the outbox is empty** (fraud-service re-checks every completed transfer when its event arrives); each run starts from an empty outbox (since 6.9 that takes seconds; the baseline ran its last three back to back).

### Metrics to add (Micrometer)
`transfers_total{status}`, `transfer_duration_seconds` (histogram), `fraud_check_duration_seconds`, `fraud_fallback_total`, `outbox_pending` (gauge), `outbox_failed_total`, `outbox_publish_lag_seconds`, `lock_wait_seconds`, HikariCP pool metrics.

Read them on the ledger at `/actuator/metrics/<name>` (ADMIN token), with Micrometer's dotted names: `transfers`, `transfer.duration`, `fraud.check.duration`, `fraud.fallback{action=sent|held}`, `outbox.pending`, `outbox.failed`, `outbox.publish.lag`, `lock.wait{where=transfer|posting}`, `hikaricp.*`. Timers also give p50/p95/p99 as `<name>.percentile?tag=phi:0.95`. Only new transfer requests are counted (not idempotent replays); the fraud timer covers the pre-check of a new transfer, open circuit breaker included. The class is `LedgerMetrics`; the outbox ones are in `OutboxPublisher`.

### Experiments (keep the results in `docs/results/`)

| # | Change | Question |
|---|---|---|
| 1 | Baseline: pessimistic locking, pool size 10 | Starting numbers |
| 2 | HikariCP pool 10 → 20 → 40 | Where does a bigger pool stop helping? *Not run: one laptop shares its CPU between all services (task 6.6).* |
| 3 | Replace `idx_account_time (account_id, created_at)` with an index on `account_id` alone, then put it back | How much does the index's second column matter for statements? *(It can't simply be removed: the foreign key `fk_post_account` needs an index starting with `account_id`.)* |
| 4 | Optimistic locking + retry (setting `banking.transfer.locking`, design in §8.5 "Optimistic mode") | Better or worse on the hot account? *Worse, also on random transfers: pessimistic stays the default (task 6.7.5).* |
| 5 | Java 21 + `spring.threads.virtual.enabled=true` | Effect on throughput and latency. *Dropped from Phase 6: belongs with a real Java 21 upgrade (task 6.8).* |
| 6 | Outbox batch size 100 → 500 | Effect on publish lag |

### Results template

| Run | Scenario | VUs | Throughput (req/s) | p50 | p95 | p99 | Errors | Reconciliation |
|---|---|---|---|---|---|---|---|---|
| 1 | random | 200 | | | | | | |

---

## 15. Frontend (Phase 7)

React + TypeScript + Vite, MUI, Redux Toolkit + RTK Query, React Hook Form + zod, in `frontend/`. Talks only to the gateway.

- Tests: Vitest + React Testing Library, the API mocked with MSW (any request a test did not answer fails it). Lint: oxlint (the Vite template's linter: ESLint rule names, much faster, and it works with TypeScript 7, which typescript-eslint does not support yet). The check is `npm run check` in `frontend/` (lint, typecheck, tests, build).

- **Customer**: Login, Signup, Dashboard (accounts and balances), Statement, New transfer, Transfer details, Alerts ("Was this you?"), Notifications, Profile.
- **Back office**: KYC queue, Customer search, Cash desk + approvals, Held transfers / fraud alerts, Freezes, Reconciliation runs, Products.
- The access token lives **in memory only**. The refresh token is the httpOnly cookie (`withCredentials: true`).
- On a 401, call `/auth/refresh` **once** (concurrent requests wait for that same call), then retry. If the refresh fails → logout. This is required, not only cheaper: each refresh uses up the cookie, and a second call with the used-up cookie looks like theft, so the server revokes the whole session (§6.1). React's development mode runs the startup refresh twice; the shared call covers that too. Not covered: two browser tabs refreshing at the same moment (rare; the user logs in again). Calls where a 401 means "wrong password" or "no session" (`/auth/login`, `/auth/refresh`, ...) are never refreshed.
- Logout: `POST /auth/logout`, then leave the page **before** clearing the RTK Query cache (a page still on screen would fetch its data again without a token).
- **Idempotency key**: create a UUID when the user presses Send. Reuse it **only** for automatic retries after a network error or 5xx. After any final answer (success or 4xx), the next submission gets a new key. Task 7.15: at most 2 automatic retries (after 1 s and 3 s) inside one API call, so only the final answer reaches the screen. If there is still no answer, the outcome is unknown: the page says so and sends the customer to the statement before any new Send (which would get a new key). Send is guarded twice against double clicks: the button is disabled while sending, and a ref ignores a second click that arrives before React has redrawn it.
- **Errors** (§12 body): one place (an RTK Query middleware) shows 403 `FORBIDDEN`, 404, 429, 5xx and "no answer" in a snackbar, the same on every screen; 401 goes to the refresh rule. 403 codes that say more (`ACCOUNT_LOCKED`, `KYC_NOT_VERIFIED`) go to the screen. The screen handles the rest: `errors[]` go under the form's fields, other 400/409/422 show the server's message in the snackbar. A screen never shows an error the central place already showed. One exception: a call whose 404 is an answer, not a problem, is listed in `SCREEN_404_ENDPOINTS` (`src/api/errors.ts`) and its screen says it in its own words. Today only the account lookup: "no active account has this number" (task 7.14).
- **Transfer form** (task 7.14): the destination number is checked in the browser first (24 digits, mod-97 check key, §8.2), so a typo is caught without a request. Only a correct number is looked up, and the masked name is shown before sending. Amounts stay strings until the server and are compared in whole cents with `BigInt`. The form checks only the per-transfer limit (a plain comparison). Money available (balance + overdraft) and today's total are sums, so the server checks them when the transfer is sent.
- **Pages by role** (§6.3): gate routes (`RequireAuth`) wrap groups of pages: not logged in → the login page, then back; wrong role → the 403 page at the same address; a reload waits for the startup refresh. A user with `mustChangePassword` is sent to `/change-password` from every page. These gates are for comfort only: the server refuses the API calls anyway. Form rules use zod; the password rules mirror `PasswordRules` (10–72 **bytes**, upper, lower, digit) and are shared by change password, signup and reset.
- Money is always shown with `Intl.NumberFormat` and the account currency: `en-GB` style, always 2 decimals, never "-0.00" (`src/format/format.ts`). Dates and times are shown in `Africa/Casablanca`, day first, 24-hour clock, whatever the computer's zone. The browser's own time-zone data must know Morocco's permanent UTC+0 from 2026-09-20 (Node 26 and Chrome 156 do); the tests run in a UTC+14 zone to catch any date shown in local time.
- **Transfers** (task 7.16): `/transfers` lists the customer's transfers (status and dates in the address, like the statement); `/transfers/{id}` shows one, with each status and failure code in plain words (shared with the send result in `transferText.ts`). An `ON_HOLD` transfer has a Cancel button for its owner, behind a confirmation. Its answer (the transfer, now `CANCELLED` with code `CANCELLED`) replaces the cached one, so the page needs no second request. A `409 INVALID_STATE` means the hold ended meanwhile: the page says so and fetches the transfer again to show how it ended. The API returns the sending account only, not the destination, so the pages show the description and reference.
- **Security alerts** (task 7.17): `/alerts` lists the customer's fraud alerts with "Was this you?" on each one not yet answered or resolved. Each answer is confirmed first, because it is final; "No" warns that the account will be frozen. The list is fetched again after any answer, so it always shows the answer the bank kept. A `409` (answered in another tab, or resolved meanwhile) shows the server's message under that alert. The customer view has no amount (only the transfer reference), so each alert links to the customer's transfers of that bank day.
- **Profile** (task 7.18): `/profile`, opened from the name in the top bar, shows `GET /api/users/me` read fresh (KYC may have been decided since the login), the national ID masked as the server sends it, and the KYC note only for a rejection. A date of birth is a calendar day, not an instant: `formatDay` shows it as that same day, with no time zone. **Editing** (task 7B.14, `PUT /api/users/me`): Edit turns the details into a form with the same rules as signup (one shared zod schema, `personalDetailsSchema`). Once KYC is `VERIFIED`, the name and date of birth are shown but locked, and the form says why; they are still sent, unchanged, because a PUT carries the whole form. If an employee verifies the customer while the form is open, the server refuses a changed name with `409 INVALID_STATE`: the form then reads the profile again, puts the verified name and date back, locks them, and keeps the typed phone and language. After a save, the answer goes into the cache and the new name into the top bar, which otherwise keeps the one from the login. Staff have no phone, date of birth, national ID or identity check, so the page leaves those out; to save the form they must give a phone and a date of birth, because the server requires every field.
- **Back office shell** (task 7.21): every staff page lives under `/back-office` (the address the staff notification links already use, §10). One list, `src/menu.tsx`, gives each menu entry its roles, and `routes.tsx` builds each entry's page gate from that same line, so the menu never shows a link the gate refuses. The roles are copied from the API, not from "an admin sees everything": the server has no role hierarchy, so an ADMIN has no Cash desk (deposits and withdrawals are EMPLOYEE only). Employees see Back office; admins also see Administration. A screen not built yet shows "not built yet (task 7.x)". Freezes have no menu entry: the API lists an account's freezes only, so they belong on the account page.
- **KYC queue** (task 7.22): `/back-office/kyc` lists customers with KYC `PENDING`, oldest signup first (`POST /api/users/search`, page in the address). Review opens `GET /api/users/{id}` in a dialog (`src/features/users/KycReviewDialog.tsx`, for the customer page of 7.23 too). Verify is confirmed first, because `VERIFIED` is final (a later decision is 409); Reject needs a reason (checked in the browser, and the server's 400 on `note` lands under the field), and a rejected customer can still be verified later. A 409 (a colleague decided first) shows the server's message in the dialog. After any answer the queue and the user are fetched again (tag `Users`).
- **Customers** (task 7.23): `/back-office/customers` searches customers (`POST /api/users/search`, role CUSTOMER, newest first; the text is looked for in email, names and phone; 1 character is refused in the browser, the server needs 2 to 100); the text and page are in the address. `/back-office/customers/{userId}` (the KYC_TO_REVIEW notification link, §10) shows the details from auth-service and the accounts from the ledger (`POST /api/accounts/search` by `ownerUserId`): two services, two calls. "Review KYC" opens the 7.22 dialog while KYC is not VERIFIED. "Open an account" (`POST /api/accounts/for-user/{userId}`) is shown to EMPLOYEE only (the API's role) and only for a VERIFIED, ACTIVE customer; a 409 or `KYC_NOT_VERIFIED` shows the server's message. The statement page sends staff back to the account's owner instead of to "/".
- **Notifications** (task 7.19): `/notifications` (the bell in the top bar) lists the inbox with the server's unread count; "Mark as read", "Mark all as read" and opening a notification's link (which marks it read) all fetch the list and the count again, so the count shown is never one counted in the browser. `/notifications/settings` sends only the types that changed; a security type's last channel on can't be unticked (the server refuses it too). Links (task 7B.12): `/transfers/ref/{reference}` looks the transfer up by its reference (events carry no id) and goes on to `/transfers/{id}`; an unknown reference and someone else's both show the 404 page. Notifications stored before that task link to `/transfers/{reference}`: the transfer page sees a UUID and sends them to the new address, so no stored row had to change. `/alerts/{alertId}` opens the customer's alerts list on the page that holds the alert, with it marked: the customer API has no single-alert call, so its place is found in the newest 100. The staff link `/back-office/reconciliation/{runId}` opens a page with that one run and its details (`GET /api/admin/reconciliation/runs/{id}`): it had no page before, so it was a 404.
- **Live badge** (task 7.20): while someone is logged in, the top bar asks for the unread count once, then takes a stream ticket and opens the stream; each `unread-count` event goes into the same cache entry, so the bell and the notifications page show the same number, and a changed count makes an open inbox fetch its list again. On a drop (or the 30-minute end) the page closes the stream itself, since the browser's own retry would reuse the used ticket and get 401, and takes a new ticket after 1, 2, 5, 10, then every 30 s; one count received resets the waits. The ticket call is a quiet endpoint: no snackbar for a background call that retries by itself. Logout closes the stream.
- Files (the statement CSV) are fetched through the shared base query, because a plain link can't send the token, and saved from the raw bytes (`src/download/saveFile.ts`): never decoded and rebuilt, so no amount can change on the way. The page adds the UTF-8 mark (BOM) when the file has none, so Excel on Windows shows accents right; the server's file stays plain RFC 4180. The download dates are the applied filter, checked like the server (both needed, at most 366 days).

### Second round: dashboards and design (Phase 7B)

Phase 7 made every feature work in the browser. Phase 7B makes the app pleasant to use and to show, before the README (Phase 8) describes it.

- **Charts**: MUI X Charts (`@mui/x-charts`, the free MIT version): made by the MUI team, so the charts take their colours and fonts from the same theme, including dark mode. Every chart sits in one shared `ChartCard` (title, loading, empty, error) and has a short text summary next to it, because a chart alone says nothing to a screen reader or a test. `ChartCard` lives in `frontend/src/charts/`; it is a labelled region (found by its title), shows a skeleton of the chart's height while loading, and one sentence when empty or failed. The chart colours are set once in `theme.ts` (`chartColors`, given to every chart as the default `colors` of `MuiChartsDataProvider`), so no chart uses MUI X's own rainbow. In tests a chart needs a fixed `width`: jsdom has no layout, and a chart that measures its box gets 0 and draws nothing.
- **Numbers come from the server, already added up.** The browser never adds up hundreds of statement lines to draw a chart: that would be slow (demo account 810 has about 15,500 postings) and the total would depend on how many pages were loaded. Two small ledger endpoints (§8, `balance-history` and `monthly-summary`) answer with one grouped SQL query each. Amounts are JSON numbers in this API (Jackson writes `BigDecimal` as a number with its two decimals, e.g. `1180.00`; the frontend's `Account.balance` is a `number`), so a chart can draw them as they come; the text summary formats them with `formatMoney`, like every amount on screen. (Corrected in task 7B.6: an earlier version of this line said amounts were strings, which the code never did.)
- **Bundle split**: each page is loaded with `React.lazy` when first opened, and the charts library only with the pages that draw charts. The login page must not download the back office.
  - Done in task 7B.2: `shell/lazyPage.ts` wraps `React.lazy` (our pages use named exports) and remembers a page once loaded, then hands it to React at once (a thenable that answers immediately), so a page is never shown twice as a skeleton. One `Suspense` in `AppShell` around the `<Outlet />` shows the shared `PageSkeleton`; the top bar and menu stay. The 404 and "not built yet" pages stay in the main file (tiny). `test/renderRoute.tsx` preloads every page before a file's tests, so they see the page, not the skeleton; `lazyPage.test.tsx` tests the skeleton itself.
  - Libraries every page needs go into three files of their own (`vite.config.ts`, `codeSplitting.groups`): `react` (218 kB), `router` (97 kB), `redux` (89 kB). They change only when a library is upgraded, so the browser keeps them cached while our code changes. MUI is not grouped: one MUI file would make the login page download the parts only the back office uses.
  - Result: one 1,040 kB file (320 kB gzipped, with Vite's chunk-size warning) became 60+ files, the biggest 218 kB, no warning. The login page downloads 20 files, about 250 kB compressed, with no back-office page and no chart code (checked in the browser on the production build, `vite preview` on port 4173: `.claude/launch.json` "frontend-build"). Opening Products then fetched 4 small files.
- **Design**: one theme file (colours, type scale, spacing, shape), one page layout (`PageHeader` with title, short help line and the page's main action), skeletons while loading instead of a lone spinner, one empty-state style.
  - Done in task 7B.3, in `frontend/src/ui/`: `PageHeader` (title as the h1 and the browser tab's title "Approvals · Bank", optional help line, main action on the right, optional "← back" link to a parent page), `LoadingState` (grey rows of about the answer's size, `role="progressbar"` named "Loading the …"; `inline` for a number still being counted), `EmptyState` (dashed box, icon, sentence, optional hint and one action). `theme.ts` holds the type scale (h1 page title, h6 section title written as h2, body2 help and table text), text and divider colours, the 8 px spacing unit and 8 px corners; cards are outlined, links underline on hover. No page shows a `CircularProgress` any more; the session check (`RequireAuth`) shows a `LoadingState` too.
  - `pages.test.tsx` reads every route from `routes.tsx` (a new route without a line there fails), opens each with the right role while the API never answers (PageHeader shown, no spinner, a LoadingState on pages that load), and opens each list page with empty answers (EmptyState shown). Each test waits for the startup session check before it ends: the app shares one refresh call (session.ts), and a test that ended early left the next one joining a refresh whose answer went to the old test's store.
  - The page header is a `div`, not a `<header>`: testing-library counts every `<header>` as a "banner", and the top bar is already the page's banner.
- **Dark mode** follows the computer's setting until the user picks one in the top bar; the choice is kept in `localStorage`, which is fine for a preference (it is not a secret, unlike the token, §15 above).
  - Done in task 7B.4 with MUI's own colour schemes: `theme.ts` has a `light` and a `dark` palette (`colorSchemes`), and `ThemeProvider` gets `defaultMode: 'system'` and `modeStorageKey: 'bank-colour-mode'` (`colourModeOptions`). MUI reads the computer's `prefers-color-scheme`, switches the palette and saves the choice itself; `useColorScheme()` gives the switch what was chosen and what the computer prefers.
  - The switch (`shell/ColourModeSwitch.tsx`) has three choices, "Same as my computer", "Light", "Dark": a two-way toggle would leave no way back to following the computer. Its name says what is on screen ("Colours: dark, same as your computer").
  - The dark palette uses the same hues made lighter (blue `#6cb4d8`, gold, green, red), each at least 4.5 : 1 against the dark cards; the deep blue of the light theme would almost vanish on a dark page. Charts get a brighter set too: the chart's default `colors` is a function of the mode (`darkChartColors`). Pages never write a colour themselves (they name palette roles such as `error.main`), so status colours change with the palette.
  - No CSS variables (`cssVariables` left off): with them MUI keeps `theme.palette.mode` at the default, and MUI X charts would never see "dark". Without them a switch re-renders the app with the new palette, which is instant at this size.
  - Tests stub `matchMedia` (`useScreen(size, colours)`): the computer's setting is followed, the switch wins, the choice survives a reload (the app is unmounted and rendered again), "Same as my computer" gives the decision back; and a chart in dark mode draws with the dark colour.
- **Phone layout**: below 600 px the side menu becomes a drawer and wide tables become one card per row. The customer pages come first (they are the ones used on a phone).
  - Done in task 7B.5. The side menu was already a drawer behind the ☰ button below 900 px (MUI `md`, since task 7.0): a 240 px menu beside the page leaves too little room on a tablet too, so the drawer starts there, not at 600 px.
  - Every list is a `ResponsiveTable` (`frontend/src/ui/`): the page gives its column names (`columns`) and writes its own `<TableRow>`s as before. Under 600 px (MUI `sm`) CSS alone turns the table into cards: the header row is hidden, each row is a bordered card, each cell a line with its column's name written before the value (`td:nth-of-type(n)::before { content: "Amount" }`), long values (account numbers) wrapping under their name. A column with no name (buttons) gets no label; a one-cell row (`colSpan`, the reconciliation detail) is no card of its own. CSS and not a second React layout: the rows are written once and nothing changes at run time.
  - MUI reverses the order inside right-aligned cells (`flex-direction: row-reverse`), which put "Amount" after the amount; the phone styles set `row` again. Found only in the browser.
  - Tests read the CSS written for phones (jsdom applies no media queries), and check that no page imports MUI's `Table` itself. Checked live at 375 × 812 with the demo customer: My accounts, a statement, My transfers, a transfer, Security alerts, Notifications, Send money: page width = screen width on each (no sideways scrolling).
- **Dashboards**: the customer home shows the total, each account's balance over 90 days, money in and out per month and the latest transfers; the back-office home shows what is waiting for this person (KYC, approvals, held transfers, open alerts), each tile linked to its page, counted with the existing searches (`totalElements` of a one-row page); the admin home adds `/api/admin/stats`, `/api/fraud/stats`, the last reconciliation run and the services' health. Tiles are fetched again every 30 s (not live: these counts are for orientation, the pages themselves are exact).
  - Done in task 7B.8 (customer balances): the home shows "Total balance" above the cards, and each open account card a 90-day balance line (`charts/BalanceChart.tsx`, from `balance-history`); the statement page shows the same chart, staff included. A closed account gets no chart (a flat 0.00 says nothing). The total is the one sum the browser does: a handful of balances the server already computed, added as whole cents in a `BigInt` (`totalByCurrency` in `format.ts`), so 0.10 + 0.20 is exactly 0.30; one line per currency, never MAD plus euros. The history query carries the `Accounts` tag like the balances, so a transfer refreshes the card and its chart together and the chart's last point always equals the card's balance. Inside a card the chart uses `ChartCard`'s `plain` form (no second border, summary under the chart). The text summary gives today's balance, the first day's, and the lowest and highest days (comparisons, not sums). Checked for demo customer 0796 (account 810): last point = balance = 14,828.51; 11, 12 and 16 Dec equal the last `balance_after` of each Casablanca day in MySQL.
  - Done in task 7B.9 (customer activity), frontend only. **Money in and out** (`charts/MonthlyChart.tsx`, from `monthly-summary`, 12 months): one pair of bars per month, for **one account at a time** (the first open one; a choice of account appears when there are several). Never all accounts added up: a transfer between two accounts of the same customer would count as money in and as money out. The query carries the `Accounts` tag like the balances, so this month's bar moves with them. **Latest transfers**: the newest five of `/api/transfers/my`, drawn by the same `TransfersTable` as the full list. **"Was this you?" banner**: shown while an alert has no answer from the customer and no decision from staff (`waitsForCustomer`, the same rule that shows the buttons on the alerts page). It counts in the newest 100 alerts, the API's largest page: enough here (9 at most per customer in the demo data) without a new endpoint. The banner and the five transfers are asked again each time the home page opens, because the bank raises alerts and decides holds by itself.
  - The two bar colours are the theme's blue and gold, not green and red as first planned. Measured for red-green colour blindness (OKLab distance × 100, 8 or more wanted): green/red gives 6.7 in light mode and 0.6 in dark mode, nearly one colour; blue/gold gives 23.7 and 18.8. The axis names every second month, counted back from the current one: left alone, the chart drops names from the right on a phone, and the current month lost its own.
  - Checked live with demo customer 0792 (account 806): the December bar equals MySQL before and after a transfer of 25.00 (money out 8,162.60, then 8,187.60), the transfer is first in the latest five after a reload, and the banner went from 2 alerts to 1 to gone as they were answered. No sideways scrolling at 375 px.
  - Task 7B.10 (staff tiles), frontend only (`features/backoffice/`): KYC to review, cash approvals, open fraud alerts, held transfers. The tiles come from the menu's entries for the role, so none leads to a page its reader may not open. Each count asks its page's own search for one row (`waitingApi.ts`); open alerts are three such calls, one per severity, all or nothing (`/api/fraud/stats` groups by severity but is ADMIN only). "Open" means status `OPEN`: an alert under investigation already has someone on it. The live check found that the frontend knew a severity `LOW` that the server never had (400), so the tile could not count and the "Low" filter of the alerts page (7.26) had never worked: removed. **Cash approvals** leaves out the reader's own requests (four eyes) and says how many there are; the approvals page then says "3 operations waiting, 2 for you to decide", so both show the same number. A failed count shows a sentence in its tile, never the old number, and no snackbar (`QUIET_ENDPOINTS`): asked every 30 s, a bank that is down would show one each time. The four pages read fresh when opened, not from the 60 s cache, so a page never disagrees with the tile just clicked.
  - Task 7B.11 (admin charts), frontend only (`pages/AdminDashboard.tsx`), under the tiles of `/back-office`: money sent per day (`VolumeChart`), then `CountChart` for transfers by status, open accounts per product, alerts by severity and by status (with the false-positive rate) and the 5 top rules, and the last reconciliation run. Read when the page opens, not every 30 s: the server reads whole tables for them. It is a lazy file of its own, so an employee's browser never downloads the charts. `CountChart` draws lying bars in one colour with the number after each bar, since the counts go from a handful to thousands; its scale ends 40 % past the longest bar because the chart cuts off what is drawn outside the plot (found in the browser: 115,513 showed as "1").
  - Both checked live on 2026-12-23: every tile equalled its page (5,406 open alerts: 316 critical, 1 high, 5,089 medium), a new signup showed on the KYC tile after 20 s, and 11, 12 and 13 December (6,218,276.02, 6,303,932.75, 41,000.00) equalled MySQL. Known limit: `/api/admin/stats` reads every transfer for the amounts (about 695,000 rows of load-test data), and the gateway gives up at 10 s. The demo of task 7B.16 passed that limit on a laptop saving power, and three charts said "could not be loaded". The slow part was a detour: MySQL walked the small index on `status` and fetched each row one by one. The hint `NO_INDEX(transfers idx_status_hold)` makes it read the table straight through: same numbers, and on that laptop the endpoint answers in 2.3 s instead of 7 to 8 s. An index that also holds the amounts would be faster still, but every transfer would pay for it, so there is none.
- **Service health** (task 7B.15): the gateway routes `/api/admin/health/{service}` to that service's `/actuator/health`, which answers only `UP` or `DOWN` (no details). `{service}` is a name from the service map (§3): one fixed route per service, placed before the ledger's `/api/admin/**`, which matches these paths too; `api-gateway` is handed to the gateway's own actuator (`forward:`). Like every route it needs a valid token and checks no role (§6.2). That gives nothing away: a customer can already see that a service is down, because its other routes answer 503. Only the admin dashboard calls it.
  - The gateway does not pass the token on here. A service checks every token it receives, even on a public path, and needs auth-service's key for that: with auth-service down, services that were fine answered 503 to a token whose key they had to fetch (seen live), and would have looked `DOWN` too.
  - The panel (`features/backoffice/ServiceHealth.tsx`) opens the admin's part of `/back-office`: five tiles with what the service does, its real name (the logs use it) and `UP`, `DOWN` or "Unknown", and one sentence that a screen reader announces when it changes. One question per service, every 30 s like the tiles, so a service that hangs keeps only its own tile waiting (the gateway gives up after 10 s).
  - `DOWN` takes a 503, from the service itself or from the gateway, **and** a gateway that says `UP` about itself. Otherwise the tile says "Unknown": every question goes through the gateway, so while it is off, or can't check tokens (started without auth-service), nobody knows how the others are. The first version noted every failure as `DOWN`, and for a moment after the gateway came back it called a healthy service down (found live, now a test).
  - Checked live on 2026-12-25: all five `UP`; notification-service stopped → its tile `DOWN` after 17.5 s, auth-service after 20.5 s, the others stayed `UP`. The worst case is one round, 30 s.

---

## 16. Project Structure

```
bank-management/
  pom.xml                     parent POM (Java 17, Spring Boot 4, Spring Cloud BOM)
  common/
    common-core/              Money, ErrorCode, error body, EventEnvelope + event records (no Spring Web)
    common-web/               exception handler, correlation id, AuditService, outbox writer and publisher, RabbitMQ topology, service-key filter & HTTP client interceptor
  gateway/                    uses common-core only (it is reactive, not servlet)
  auth-service/
  ledger-service/
  fraud-service/
  notification-service/
  frontend/
  load-tests/                 k6 scripts
  data/                       Python, not part of the Maven build (Phase 9, §21): bankdata/ package, tests/, notebooks/, out/ (git-ignored); Phase 10 adds spark/, bridge/, replay/ (§22)
  scoring-service/            Python FastAPI, port 8085 (Phase 10, §22)
  deploy/                     Dockerfiles, compose.yaml (the bank), compose.data.yaml (Neo4j, MongoDB), Caddyfile (Phase 11, §23)
  report/                     the PFE report and slides, build_figures.py, figures/, diagrams/ (Phase 12, §24)
  docs/
    DESIGN.md
    adr/                      one short file per decision
    results/                  load-test results
  .env.example                every secret name, no values
```

---

## 17. Local Setup (no containers)

**Prerequisites**: JDK 17, Maven 3.9+, MySQL 8, RabbitMQ (management plugin on), Zipkin (`java -jar zipkin.jar`), Node 22 or newer (frontend only; Vite 8 needs 20.19+, built on Node 26), GreenMail standalone 2.1.17 (optional, `C:\Users\PC\tools\greenmail`).

**Emails in development**: GreenMail, a mail catcher on this PC (SMTP `127.0.0.1:1025`, API `http://127.0.0.1:8025`), with `SMTP_HOST=127.0.0.1` and `SMTP_PORT=1025`. Nothing reaches a real person and there is no monthly limit. `scripts/show-emails.ps1` prints the caught emails (GreenMail has no inbox page, only an API). History: Mailtrap's free sandbox was used first (task 4.11) and still works when those two variables are removed, but its monthly allowance ran out on 2026-12-12 (every login answered "Authentication failed"). Mailpit replaced it the same day, until Windows Smart App Control started blocking `mailpit.exe` because it is not code-signed. GreenMail is a Java jar run by the signed `java.exe`, like Zipkin, so Smart App Control has nothing to block. Settings: 127.0.0.1 only; `greenmail.auth.disabled`, so the services can keep sending the Mailtrap username and password; `greenmail.setup.starttlsenabled=false`, because GreenMail would otherwise offer STARTTLS with a certificate the services don't trust ("Could not convert socket to TLS"), and plain SMTP is fine for a connection that never leaves this PC; the API moved from its default 8080 (the gateway's port) to 8025. Emails are kept in memory, so Stop Bank deletes them. If the mail catcher can't start, `start-bank.ps1` prints a warning and starts the bank anyway; emails wait in the database and are retried.

```sql
CREATE DATABASE auth_db;
CREATE DATABASE ledger_db;
CREATE DATABASE fraud_db;
CREATE DATABASE notification_db;
-- one MySQL user per service, with rights only on its own schema (and its *_test schema)
```

**Secrets** (environment variables, never committed): DB passwords, JWT private key path, AES and HMAC keys, service keys, SMTP credentials, initial admin password.

**Time zone**: every `DATETIME` column holds **UTC**, whoever writes it. Hibernate gets `hibernate.jdbc.time_zone: UTC`, and every datasource URL ends with `?connectionTimeZone=UTC`, so plain JDBC (`JdbcTemplate`) writes UTC too. Without the URL setting the driver used the JVM's zone, and the same moment was stored one hour apart depending on the writer. The bank's business day (Casablanca) is applied in Java, never stored. Its offset comes from the JDK's time-zone data, so **keep the JDK up to date**: since 2026-09-20 Morocco is on UTC+0 for good (tzdata 2026c), and an older JDK still says UTC+1, which puts "today", the night rule and the snapshots one hour off. Tests never hard-code an offset for a date after a known change: they use a date that every version agrees on (June 2026, UTC+1), or compute the offset from `ZoneId`.

**Seed data**:
- Flyway SQL seeds products CURRENT and SAVINGS, the system accounts plus the opening equity entry, and the 5 fraud rules.
- The first ADMIN user is created by a startup `ApplicationRunner` in auth-service (only if no admin exists yet). Plain SQL can't do it, because the password comes from an environment variable and must be BCrypt-hashed in Java. It must be changed at first login.

**Start order**: MySQL → RabbitMQ → Zipkin → auth → ledger → fraud → notification → gateway → frontend.

**One-click start** (tasks 6.12 and 7B.0): `scripts/start-bank.ps1` (desktop shortcut "Start Bank") does the whole start order above, frontend included, and opens the browser on the login page; `scripts/stop-bank.ps1` ("Stop Bank") undoes it.
- **Frontend**: Vite on 5173, started hidden while the services boot, its pid written in `pids.txt` as `frontend`. `npm install` runs first only when `node_modules` is missing or `package-lock.json` is newer than `node_modules/.package-lock.json` (npm rewrites that file at the end of each install). Vite is started as `node node_modules\vite\bin\vite.js`, not `npm run dev`: npm would be a parent process with node under it, and the pid written down would be npm's. Stop still uses `taskkill /T` (the whole process tree) and stops the frontend first.
- **The browser** opens on `http://localhost:5173/login` once `GET /api/products` answers through Vite's proxy, the gateway and the ledger: the same path the login page uses. `-NoBrowser` skips it (timing runs).
- **RabbitMQ is waited for after the browser opens**, not before: login doesn't need it (events wait in the outbox), and it is often the last thing up.
- **Start times** (nothing running, plugged in, 2026-12-14). Before (6.12 script, no frontend, to "everything up"): 41.1, 30.1, 32.6 s at 09:55. After (this script, to "login page ready", frontend included): 48.8, 51.4, 44.6 s at 10:12. The machine itself had slowed by then, so both were run again one after the other at 10:18: before 47.9, 47.2 s; after 47.5, 46.0 s. So the frontend and the browser cost nothing (Vite starts in ~1 s while the services boot), and the start is no faster either. Almost all of it is the five services booting at once (each 20–35 s, as they compete for the CPU). Always compare runs from the same hour.
- **Class data sharing (AppCDS) was tried and dropped.** Idea: a training run saves the ~15,000 prepared classes of each service in an archive (`-XX:ArchiveClassesAtExit`, stopped right after the Spring context is built with `-Dspring.context.exit=onRefresh`), and later starts map it (`-XX:SharedArchiveFile`). It needs the jar unpacked first (`java -Djarmode=tools -jar x.jar extract`). Measured in the same hour: 33.8, 45.4, 42.5 s with archives (average 40.6) against 47.2, 45.2, 46.8 s without (46.4): about 12 %, under the 20 % the task asked for. And each new build would cost a training run of ~2.5 min (the JVM is much slower while it records classes). Not worth the extra moving parts; JDK 25's AOT cache (JEP 483/514) may be worth a new try after a JDK upgrade.
- **Terminal tabs in the Claude app** end the processes started from them when the tab closes. The desktop shortcut's own window does not. So run Stop Bank before closing a tab that ran Start Bank.
- MySQL, RabbitMQ, Zipkin and GreenMail are started only if their port is closed, so a broker you started yourself is left alone. Port 3306 must answer as MySQL **8.4**: XAMPP's MariaDB on the same port is refused, not used.
- The 5 services only need **MySQL** to start: not each other, and not RabbitMQ (`TopologyInitializer` starts anyway, events wait in the outbox, and the queues are declared on the first connection). So they start **in parallel**, while RabbitMQ (~20 s) is still starting; the script waits for RabbitMQ at the end. One after the other they took ~50 s.
- Services run from **copies** of the jars in `.run/` (git-ignored, with the logs and `pids.txt`). A running service then never locks `target/*.jar`, and `mvn verify` can rebuild while the bank runs.
- The jars are rebuilt (`mvn package -DskipTests`) only when a source file is newer than its jar. `-Build` forces it, `-Demo` adds the `demo` profile to auth and ledger.
- Passwords come from the User environment variables, as everywhere else.
- Stop stops only the PIDs the start script wrote down. MySQL (`mysqladmin shutdown`) and RabbitMQ (`rabbitmqctl stop`) are shut down cleanly, and only when the start script started them.

**Demo data** (task 6.3, for the load tests): start auth-service **and** ledger-service with the profile `demo` added (`dev,demo`).
- auth-service creates `customer0001@demo.bank.local` … `customer1000@demo.bank.local` (`DEMO_CUSTOMERS`), KYC VERIFIED by the admin, all with the password `DEMO_PASSWORD` (one BCrypt hash shared, else 1,000 hashes cost ~100 s at each start). **No `user.*` events** for them: notification-service never learns their address, so a load test makes in-app notifications but no emails. (`user.registered` would also make 1,000 WELCOME notifications and 1,000 KYC_TO_REVIEW per employee.)
- Without an event, notification-service doesn't know their language either, and writes to them in French (§10). After a demo seed, run `scripts/backfill-demo-directory.ps1` once: it copies each demo customer's first name, language, role and status from `auth_db.users` into `notification_db.user_directory`, with the user's real version and the same "only if newer" rule as the events, so a later real event still wins and a second run changes nothing. The email address stays empty unless you add `-WithEmail` (with the dev pause of 2 s per email, a load test's emails would delay real ones for hours). It reads one service's database and writes another's, which no service may do (§3, rule 2). A dev script may, because it runs only on this PC's MySQL.
- auth tells the ledger who they are at `GET /internal/demo/customers` (demo profile only, service key; 503 until its seeding is done).
- ledger-service opens a CURRENT account for each through `AccountService` (KYC checked) and makes a real **10,000.00** cash deposit from the vault (`DEMO_STARTING_BALANCE`), recorded as made by the admin, and raises the account's daily transfer limit to 1,000,000.00 (the product's 5,000.00 stops a load test after ~200 transfers per account; per-transfer limit and overdraft unchanged). Then it writes `load-tests/data/demo-customers.csv` (`email,userId,accountId,accountNumber`, no password; git-ignored).
- Both run again without harm: what exists is skipped. Reconciliation is OK afterwards.
- **No pre-made tokens**: an access token lasts 10 minutes, shorter than a test run. The k6 scripts log in themselves, once per user (a login is a BCrypt check, ~0.25 s of CPU on auth).

---

## 18. Roadmap

Go at your own pace. The week counts are only a guide.

| Phase | Weeks | Build | Done when |
|---|---|---|---|
| **0. Setup** | 0.5 | Pick Boot 4 + matching Spring Cloud versions on start.spring.io. Parent POM, common modules, ledger-service skeleton, Flyway, error handling, `open-in-view=false` | `mvn verify` passes and the app starts on MySQL |
| **1. Ledger core** | 3 | Products, system accounts, customer accounts, `PostingService`, cash desk (with four-eyes), transfers, idempotency, freezes, statements, reversals. **Stubs under profile `dev`**: auth (a filter reading `X-Debug-User-Id`), KYC client (always VERIFIED), fraud client (always ALLOW). Outbox rows are already written in the same transactions; nothing publishes them yet | All endpoints in Swagger. Every operation produces balanced entries |
| **2. Prove it** | 1 | Unit, integration and the 6 concurrency tests, reconciliation job, scheduled jobs + ShedLock | All concurrency tests green, reconciliation OK. Bonus lesson: switch the posting transaction back to REPEATABLE READ with a read before the lock, and watch the daily-limit test fail |
| **3. Security** | 1.5 | auth-service, RS256 + JWKS, refresh rotation with reuse detection, roles, KYC, staff creation. Gateway in front. Dev auth filter removed | Ledger accepts only valid JWTs. Role tests green |
| **4. Events** | 1.5 | RabbitMQ topology, outbox publisher (ledger rows exist since Phase 1), outbox in auth, notification-service with user directory, emails, SSE | Kill RabbitMQ, make transfers, restart it: every event still arrives, exactly once in effect |
| **5. Fraud** | 1 | fraud-service replaces the fraud stub: pre-check with fail policy, holds, alerts, freeze and release through events | Test: fraud down → small transfers pass, big ones are held, then released by the recheck job |
| **6. Measure** | 1 | Metrics, Zipkin, k6 scenarios, the 6 experiments, results written down | Results table filled in, reconciliation OK after every run |
| **7. Frontend** | 3 | React app (TypeScript), 30 small tasks | Full demo: signup → KYC → deposit → transfer → fraud hold → resolve |
| **7B. Dashboards and design** | 1.5 | Charts, bundle split, design pass, dark mode, phone layout, two ledger summary endpoints, customer / staff / admin dashboards, the gaps left by Phase 7 (notification links, product reactivation, profile editing, service health) | The demo of Phase 7 again, now on the dashboards, on a phone-sized screen too; screenshots in `docs/screenshots/` |
| **8. Polish** | 0.5 | README with diagram, ADRs, Swagger descriptions, demo video | Someone else can run it from the README |
| **9. Data foundation** | trimester 1 | Python project, one data contract, open-data calibration, a generator of labelled fraud, pseudonymised export from the bank, a sample through the real bank, exploration notebook, statistical tests, point-in-time features, time-split training sets, cost model, Prefect flow, BPMN of three workflows, Metabase dashboard (§21) | Millions of validated transfers in Parquet, features with no leakage, one command runs the whole flow, `docs/results/phase-9.md` written |
| **10. Big data and ML** | trimester 2 | WSL2, one-node Hadoop (HDFS, YARN), a lake in three zones, Kafka with a bridge from RabbitMQ and a replayer, Spark batch and streaming features, Redis feature store, rules vs Isolation Forest vs LR / RF / XGBoost vs Spark MLlib, NLP on descriptions, customer segments, MLflow, scoring-service, shadow mode in fraud-service (§22) | The comparison table on the test months (precision, recall, PR-AUC, cost in MAD, time), the shadow run compared, `docs/results/phase-10.md` written |
| **11. Deep learning, graphs, cloud** | trimester 3 | Docker images and compose, hold-out 2 with adapted fraud, LSTM and autoencoder, Neo4j graph and graph features, MongoDB case files, SHAP reasons on the alert page, drift (PSI), feedback loop with champion / challenger, fairness check, hybrid mode if the shadow run allows it, cloud demo on Azure for Students, optional local assistant (§23) | The second comparison table on hold-out 2, the cloud demo reachable over HTTPS within its budget, `docs/results/phase-11.md` written |
| **12. The PFE** | end of the year | One script for every figure and table, literature review in Zotero, diagrams, the report (written by the user), slides, a demo with three fallbacks, jury questions and mock defenses (§24) | The report and slides approved by the supervisor, every number matching the results, the defense rehearsed on time |

---

## 19. Decisions (ADR summary)

| # | Decision | Why | Trade-off |
|---|---|---|---|
| 1 | Balances and journal in one service | A transfer is one local transaction: atomic, no saga | ledger-service is the biggest service |
| 2 | Double-entry with system accounts | Money is never created or lost, and that can be proven | More rows per operation |
| 3 | Pessimistic locking first | Simple and correct. Ordered locking prevents deadlocks | Hot accounts serialize (measured in Phase 6) |
| 4 | RS256 + each service validates | No trust in headers. Only auth can sign | Services need the JWKS URL |
| 5 | Outbox in every producer | No lost events between the database and the broker | Polling delay (about 1 s) |
| 6 | Freeze blocks debits only | Refunds and incoming money still work | Frozen accounts can keep receiving money |
| 7 | Fraud: fail open for small amounts, hold large ones | Availability for normal use, safety for risky amounts | Some small fraud can pass while fraud-service is down |
| 8 | Notification keeps its own user directory | No sync calls, works when auth is down | Eventually consistent (a few seconds) |
| 9 | No Eureka / Config Server in v1 | Little value for 4 services. Less to learn at once | Fixed URLs; add later as a stretch goal |
| 10 | Real MySQL in tests, not H2 | Tests run the real migrations and SQL | Needs a local test schema |
| 11 | Spring Boot 4 | The current supported line; learn the modern APIs | Fewer tutorials; some names changed (Jackson 3, modular starters) |
| 12 | HTTP interface clients, not OpenFeign | Built into Spring; OpenFeign is in maintenance mode | A bit more setup than Feign |
| 13 | READ COMMITTED + lock first for postings | Avoids MySQL snapshot and Hibernate stale-entity traps in limit and balance checks | Must be set explicitly on posting transactions |
| 14 | System accounts not locked, balance computed | No global bottleneck on the cash vault or fee income | Their balance costs a query (fine for reports) |

### Known limitations (accepted in v1)
- One currency (MAD) in practice. The schema already stores the currency.
- An access token stays valid up to 10 minutes after a lock or role change.
- Single instance per service. ShedLock and `SKIP LOCKED` are already there for scaling later.
- Rate limiting is in memory (per gateway instance).
- Reversals that touch a closed account are refused. Fixing that needs a manual-adjustment feature (stretch goal).

---

## 20. Stretch Goals

- Java 21 upgrade with virtual threads (Phase 6 experiment)
- Beneficiaries (saved recipients) and scheduled transfers
- Debit cards with authorization simulation and a card settlement system account
- Loans: amortization, disbursement from a `LOAN_RECEIVABLE` asset account, repayments
- Multi-currency with FX and a currency position account
- Funds reservation (an "available balance" that counts held transfers)
- Email verification at signup, KYC document upload
- OAuth2 client-credentials for service-to-service calls, JWT key rotation (`kid`)
- Redis rate limiter, Eureka + Config Server, Testcontainers (if Docker becomes available)
- Property-based tests with jqwik ("any random sequence of operations keeps the books balanced")

---

## 21. Data Foundation (Phase 9)

Phases 1–8 built the bank. From Phase 9 on, the bank becomes the platform of a master's final project (PFE, AI and Big Data): **fraud detection with machine learning on big data**. Phase 9 follows the first trimester's modules (Python, statistics, pre-processing, data visualisation, BPM, open data) and prepares the data that Phase 10 (Spark and ML) will learn from.

### Why the bank's own data is not enough
The dev database has a few thousand real transfers and almost no fraud. A model needs **millions** of transfers, with fraud **labelled** (we know which ones are fraud). Real bank data is private, so the data is **generated**, then checked against the real system (a sample goes through the real bank, task 9.8). Reports on fraud detection often use generated data for this reason; the report must say how it was made.

### Everything free (the user's rule)
Every tool of Phase 9 and later is free, with no trial that ends and no card asked:
- **Open source, free:** Python, pandas, pyarrow, SciPy, scikit-learn, imbalanced-learn, Jupyter, pytest, ruff, MySQL Community.
- **Prefect:** the open-source version, run on this PC (`prefect server start`). Prefect Cloud, the paid hosted service, is not used.
- **Metabase:** the open-source edition (the free jar). The Pro and Enterprise editions are paid and not used.
- **BPMN:** bpmn.io and Camunda Modeler (desktop), both free.
- **Power BI** (only if the course uses it): Power BI Desktop is free; sharing reports online needs a paid licence, so reports stay as files.
- **GitHub Actions:** the repository is public, and public repositories get standard runners free with no minute limit.
- **Open data:** Bank Al-Maghrib and HCP publish theirs free.
- **Later phases** follow the same rule: Kafka, Spark, Hadoop, MLflow, FastAPI and Neo4j Community Edition are free; the cloud only through a student offer or an always-free tier that asks no card; an LLM only through a free local model (for example Ollama) or not at all.
- A tool that is free only for a limited time, or only up to a usage limit we might pass, is not chosen. If nothing free exists for a need, the task says so and the user decides.

### Where it lives
- A Python project in `data/`, next to the Maven modules but not part of the Maven build. Java stays for the bank; Python is the language of the data courses and of the ML libraries.
- A virtual environment `data/.venv` (git-ignored) and pinned versions in `data/requirements.txt`. The Python version is the newest one that pandas, pyarrow and scikit-learn publish ready-made wheels for (task 9.1 checks it: a version that is too new makes pip try to compile them).
- Code in `data/bankdata/` (a package), tests in `data/tests/` (pytest), notebooks in `data/notebooks/`, outputs in `data/out/` (git-ignored: big files never go into git).
- Check for Python-only tasks: `pytest` and `ruff check` in `data/`, locally and in GitHub Actions (a second job next to Maven's). `mvn verify` only when a task changes Java code or a script of the bank.

### One data contract
The generator and the export from MySQL write **the same tables, with the same columns** (`bankdata/schema.py`), so every notebook and later every Spark job works on either one. A `validate(frame)` function checks a table against it.

| Table | Main columns |
|---|---|
| customers | customer_id, birth_year, city, income_band, signup_at, segment (generated only) |
| accounts | account_id, customer_id, product (CURRENT / SAVINGS), opened_at |
| transfers | transfer_id, created_at (UTC), from_account_id, to_account_id, amount (decimal, 2 places), channel, description, status, **is_fraud**, **fraud_pattern** (null when normal), source (`generated` / `bank`) |
| cash_operations | operation_id, account_id, type (DEPOSIT / WITHDRAWAL), amount, created_at |
| fraud_checks | transfer_id, decision, score, triggered_rules (real bank data only; Phase 10 adds the rules' answers for generated data) |

- Amounts are **decimals, not floats**, in the files (Parquet `decimal(19,2)`), like `BigDecimal` in the bank. A notebook may turn them into floats to draw or to train; the stored value stays exact.
- Times are **UTC** in the files, as in MySQL (§17). The bank day (Casablanca) is computed when needed, never stored.
- Format: **Parquet**, split by month (`transfers/month=2026-01/…`). Parquet is compressed and stores column types, pandas and Spark both read it, and Phase 10 can read one month without the rest.

### The generator
- **Simulates people, not rows.** Each customer has a segment (student, employee, retiree, small business), an income band and habits: salary on a fixed day, bills, rent, transfers to a few regular contacts, more activity in the day than at night, more at the start of the month. The transfers come out of these habits.
- **Calibrated with open data** where it exists (Bank Al-Maghrib payment statistics, HCP population and income figures). `data/calibration.yaml` holds every number; `docs/data/SOURCES.md` gives the source and date of each, or says plainly "assumption" when no source was found. The report quotes this file.
- **Fraud is planted on top**, at a set rate (default 0.5 % of transfers) and labelled with its pattern:

| Pattern | What happens | What should give it away |
|---|---|---|
| ACCOUNT_TAKEOVER | someone else gets into an account and empties it: a few large transfers to new recipients, often at night, within an hour | amount far above the customer's usual, new recipient, unusual hour, burst |
| MONEY_MULE | an account receives many small transfers from different senders, then sends almost all of it on within hours | many different senders in, quick money out, account often new |
| STRUCTURING | many transfers just under a limit (e.g. under 20,000, under 3,000) in a short time, to stay below the rules | many similar amounts just under the rules' thresholds |

- **Reproducible**: one random seed in the settings; the same seed gives the same files (a test checks it). The report can then say exactly which data it used.
- **Money is conserved**: every transfer leaves one account and enters another, and no account goes below zero (no overdraft, like the bank's products). The same idea as the ledger's reconciliation, checked by a test.
- **Generated in chunks** (one month at a time, written to disk before the next), so memory stays small whatever the total size.
- **Not written into MySQL.** Millions of generated rows in `ledger_db` would slow the bank, fill MySQL's binary log (it keeps a copy of every change, so the disk use doubles) and mix fake data with the demo. Only the small sample of task 9.8 goes through the bank.
- **Size**: first 100,000 transfers, measured (time, disk, memory). The full run (target 5 million, about 0.5 GB of Parquet) only after the user agrees on the time measured, plugged in, with the bank stopped.

### Export from the bank
`bankdata/export.py` reads `ledger_db` and `fraud_db` and writes the same tables with `source = bank`. It logs in as a MySQL user `analytics_reader` with **SELECT only** on the tables it needs (password from the environment variable `ANALYTICS_DB_PASSWORD`, listed in `.env.example`). §3 rule 2 says no service reads another service's database: this is not a service, it is an analysis tool that only reads, like `backfill-demo-directory.ps1` (§17). Real fraud labels come from resolved alerts (`CONFIRMED_FRAUD` = fraud, `FALSE_POSITIVE` = not fraud).

### Privacy (pseudonymised export)
Data that leaves the bank for analysis must not say who a person is. Morocco's law 09-08 on personal data (overseen by the CNDP) asks to collect only what the purpose needs; the same idea is in Europe's GDPR. The export follows it:
- **Never exported**: names, email addresses, phone numbers, national ID numbers, account numbers, `auth_db` as a whole (the export doesn't read it), free-text notes written by staff. The ledger and fraud tables used don't hold names, so this is mostly a matter of not adding them.
- **Made coarser**: a date of birth becomes a birth year; a city stays a city (no address).
- **IDs pseudonymised** with a **keyed hash** (HMAC-SHA256 with the secret `ANALYTICS_PSEUDO_KEY`, from the environment, never in the files). A plain hash would not protect anything: the IDs are small numbers, so anyone could hash 1, 2, 3… and find them back. With a key, the same customer still gets the same pseudonym in every table (joins keep working), but only someone who has the key can link it back.
- Transfer descriptions are typed by customers and may hold names: they are exported only after names and digits are masked (`[NAME]`, `[NUMBER]`), or dropped if the masking test fails.
- `docs/data/PRIVACY.md` lists every exported column, why it is needed, and how it was protected. The report quotes it.

Generated data has no real person in it, so this applies to the bank export only.

### Statistical tests
Charts show a difference; a test says whether it could be chance. The exploration (task 9.9) is followed by tests (task 9.10), each with its question, why that test fits, and the result in words:
- Fraud vs normal, for numbers (amount, transfers in the last hour): **Mann-Whitney U**, because amounts are far from a bell curve (a t-test assumes one). With millions of rows almost any difference is "significant", so the **effect size** is given too: a tiny but certain difference is useless for a model.
- Fraud vs normal, for categories (hour band, new recipient, segment): **chi-square** test of independence, with Cramér's V as the effect size.
- Generated vs real bank data: **Kolmogorov-Smirnov** test on amounts and hours, to see how close the generator is to reality, and where it is not.
- Tests run on a random sample (e.g. 100,000 rows) with a fixed seed: the conclusions don't change with more rows, and the notebook stays fast.

### Features (point in time)
A feature describes a transfer **using only what was known before it**. Example: "transfers from this account in the last hour" counts the earlier ones, never this one or later ones. Otherwise the model learns from the future and looks great in tests, then fails in real life (this mistake is called *leakage*). A test checks it for every feature.

First set (Phase 10 may add more): amount; amount ÷ the customer's average over 30 days; transfers from the account in the last 1 h and 24 h; new recipient (never paid before); hour and day of the week (bank time); minutes since the account's last transfer; for the recipient: different senders in the last 24 h and how fast money left again; account age in days; amount just under a rule threshold.

### Training data
- **Split by time, not at random**: train on the first months, validate on the next, test on the last ones. A random split would put the same fraud burst in both train and test. A time split is also how the model will be used: trained on the past, run on the future.
- **Imbalance** (fraud is about 0.5 %): three ways are prepared, and Phase 10 compares them: class weights, undersampling the normal transfers, and SMOTE (synthetic fraud examples). Any resampling touches **the training set only**: the test set keeps the real fraud rate, or the results would be too good to be true.

### Workflows (BPM)
Three of the bank's real workflows are drawn in BPMN 2.0 with bpmn.io or Camunda Modeler: KYC review (§7), cash operation with four-eyes approval (§8), fraud alert review (§9). Files in `docs/bpmn/` (`.bpmn` plus a `.png`). Every task and decision in a diagram is something the API really does: the diagrams describe the bank, they don't add to it.

### Dashboard
- Metabase (one Java jar, like Zipkin and GreenMail, so Smart App Control has nothing to block) reads a small MySQL schema `analytics_db`. It runs on port 3030 (`MB_JETTY_PORT`): its default 3000 is taken by other projects on this PC.
- `analytics_db` holds **summaries**, not millions of rows: transfers and fraud per day, per hour, per pattern, per segment; amount bands. They are built from the Parquet files by `bankdata/summaries.py` and fully replaced on each run.
- If the course uses Power BI, it can read the same Parquet files directly; nothing in the project depends on Metabase.

### The pipeline as a workflow (Prefect)
Generate → validate → features → training sets → summaries are separate scripts. Run by hand, a step can be forgotten or run on old files. **Prefect** (a Python workflow tool, part of the BPM and workflow module) turns them into one flow:
- Each step is a Prefect **task**; the flow runs them in order, retries a failed step once, and stops the next ones if a step fails (no features from data that failed validation).
- A step is skipped when its inputs haven't changed since its last successful run (Prefect's cache, keyed on the input files and settings), so running the whole flow again after a small change is quick.
- The flow takes the settings (seed, size, months) as parameters; one command runs it: `python -m bankdata.flow`. It also runs with no Prefect server (useful in CI); the local Prefect UI (`prefect server start --port 4201`, SQLite; not the default 4200, which Smart Task Manager's frontend uses on this PC) shows the runs, their times and failures, which the report can show.
- Why Prefect and not Airflow: Airflow does not run on Windows without Docker or WSL; Prefect is a pip package and runs here as it is. The idea (a graph of steps with retries and a schedule) is the same.

### Money, not only accuracy (cost model)
"95 % accuracy" means nothing when 99.5 % of transfers are normal: a model that never says "fraud" gets 99.5 %. The project measures every detector (the rules now, the models later) in **money**, on top of precision and recall:
- A **missed fraud** costs its amount (the money is gone).
- A **false alarm** costs the staff time to review it, plus a smaller cost for the annoyed customer (a held transfer). Both are numbers in `calibration.yaml` (§ "The generator"), each with its source or marked as an assumption.
- **Cost of a detector = missed fraud amounts + false alarms × cost of one alarm.** The best detector is the cheapest, not the most accurate. The cost is shown next to precision, recall and PR-AUC, never instead of them.
- `bankdata/cost.py` computes it, so the rules (task 9.8) and every later model are counted the same way.

### Decided for Phase 10: shadow mode
When a model is ready, it first runs in **shadow mode**: fraud-service asks the model too, for every live pre-check, and **stores its answer next to the rules' decision, but the rules still decide alone**. Nothing changes for customers. After a while the two are compared on the same real transfers, with the cost model above. This is how banks bring in a new model without risk; only then could the model get a say. Built in Phase 10 (§22); written here so Phase 9's data and cost code are made with it in mind.

### What Phase 9 hands to Phase 10
Validated Parquet files (generated and pseudonymised bank data), the feature code, the time-split training sets with their resampled versions, the cost model, the Prefect flow, and `docs/results/phase-9.md`: data size, fraud rate per pattern, generation time, the main findings of the exploration and the tests, and the rules' cost on the sample of task 9.8.

---

## 22. Big Data and Machine Learning (Phase 10)

Phase 10 follows the second trimester (Hadoop ecosystem, Spark, machine learning algorithms, data and text mining, NLP). It answers the PFE's main question with numbers: **do machine-learning models catch more fraud than the bank's rules, for less money, fast enough to be used live?** Everything stays free (§21 "Everything free").

### Where the big data tools run: WSL2
Hadoop and Kafka are built for Linux; on Windows they need workarounds that break often (Hadoop needs extra native files, Kafka is not supported on Windows). So they run in **WSL2** (Windows Subsystem for Linux, free, from Microsoft) with **Ubuntu**, installed the normal Linux way, like on a real server. Not in Docker: Docker on this PC also needs WSL2 first (Docker's client is installed, but its engine can't start without it), uses more memory, and would hide the installs the Hadoop module is about. Docker comes back in Phase 11 for the cloud.
- **Installing WSL2 is the user's job** (`wsl --install -d Ubuntu`, admin rights, one restart): it changes Windows itself.
- `%USERPROFILE%\.wslconfig`: `networkingMode=mirrored`, so `localhost` is the same address on both sides (the bank on Windows reaches Kafka in WSL, and Python on Windows reaches HDFS); `memory=12GB` so the Linux side can't take the whole PC (31 GB); `processors=8`.
- One JDK 17 inside Ubuntu for Hadoop, Kafka and Spark (the same major version as the bank).
- `scripts/start-data.ps1` / `stop-data.ps1` start and stop them in order (HDFS → YARN → Kafka → Redis), like Start Bank does for the bank (§17). The bank does not need them: Phase 10's pieces are all optional for the bank, which keeps working when they are off.

**Ports** (all checked against the port map; added to it at task 10.1):

| Port | What |
|---|---|
| 9000 | HDFS NameNode (`fs.defaultFS = hdfs://localhost:9000`) |
| 9870 | HDFS web UI |
| 8088 | YARN ResourceManager UI |
| 9092 | Kafka broker (KRaft mode, no ZooKeeper); 9093 its controller |
| 6379 | Redis |
| 4040 | Spark UI of the running job |
| 5000 | MLflow UI |
| 8085 | scoring-service |

### The Hadoop ecosystem: one-node cluster
- **HDFS** and **YARN** in pseudo-distributed mode: every daemon on one machine, but the real ones, configured as on a cluster. Replication factor 1 (one disk).
- **The data lake** in HDFS, three zones: `/lake/raw` (files as they arrived: Phase 9 Parquet, bridge output), `/lake/clean` (validated against the §21 contract), `/lake/features` (feature tables). A file moves forward only through a job that checks it, never by hand.
- **Tables over the lake**: Spark SQL tables (the Hive catalog built into Spark, its metastore in a local Derby database), so the lake can be queried in SQL like the course's Hive examples, without installing Hive separately.
- **Spark runs on YARN** (`spark-submit --master yarn`) for the jobs that go into the report, and in local mode for tests (fast, no cluster needed). Both on the same code.

### Streams: Kafka
The bank publishes its events on RabbitMQ (§4, §11). Spark's streaming reads Kafka, not RabbitMQ, and Kafka keeps every event for days so a job can read them again. So events are copied into Kafka:
- **The bridge** (`data/bridge/`, Python): reads its own queue `data.bridge`, bound to the transfer and fraud events, and writes each event to Kafka. **It acknowledges RabbitMQ only after Kafka confirmed the write**, so a crash in between sends the event again instead of losing it (*at least once*). Duplicates are expected and removed downstream by the envelope's `eventId` (§5.5), the same rule as the services' `processed_events`. There is a ready-made RabbitMQ connector for Kafka Connect, but it is not free (Confluent licence), and the bridge is small.
- **The replayer** (`data/replay/`): sends generated transfers (Phase 9) into Kafka at a chosen speed (for example a month in 10 minutes), because the bank alone makes far too little traffic for a big data test.
- **Topics**: `bank.transfers` and `bank.fraud`, 6 partitions each, **keyed by the sending account**, so one account's transfers stay in order (counts over time depend on order). Retention 7 days.

### Features: batch and streaming, the same numbers
- **Batch features in Spark** (`data/spark/features.py`): Phase 9's features (§21), rewritten with Spark window functions, over the whole history. A test compares them with the pandas version on a sample: **they must be equal**. Two codes for one feature is a common source of silent bugs.
- **Streaming features** (Spark Structured Streaming): the same per-account and per-recipient windows, updated from Kafka as transfers arrive, written to **Redis** (one key per account; a feature store: the latest values, ready to read in under a millisecond). A watermark of 10 minutes: an event later than that is not counted, and the job counts how many were dropped.
- **Training/serving skew**: a model trained on one version of a feature and served with another gives worse answers without any error. A test replays known transfers, then compares, for the same transfers, the features read from Redis with the batch features. Differences are measured and written down; the expected one is **freshness**: a transfer from the last few seconds may not be in Redis yet, which matters most for bursts (ACCOUNT_TAKEOVER). The report shows how big that lag is.
- Redis is free to use (Redis 8 is open source under AGPL; Valkey is an alternative if needed).

### Detectors compared
All of them are scored on the **same** validation and test months (§21 time split), with the **same** cost model (§21), per fraud pattern and overall:
1. **The rules** (baseline): the five rules of §9, rewritten in Python (`bankdata/rules.py`) to run on millions of generated transfers. A test proves they give the same decision as the Java rules on the sample of task 9.8.
2. **Unsupervised**: Isolation Forest (finds unusual transfers without labels). Fraud in real life is often unlabelled, so this answers "how far can we get without labels?"
3. **Supervised models**: Logistic Regression (simple, explainable baseline), Random Forest, and **XGBoost** (gradient boosting, usually the strongest on tables like these). Each with the three imbalance options of §21 (class weights, undersampling, SMOTE).
4. **Spark MLlib** (gradient-boosted trees, trained on YARN on the full data): the "big data" way, compared with scikit-learn on time and quality.
5. **Text**: TF-IDF on transfer descriptions with Logistic Regression, alone and added to the best model, to see whether words add anything.
6. **Segments** (data mining): K-Means groups customers by behaviour; the segment becomes a feature, and the report shows what each group looks like.

Rules for a fair comparison:
- Settings (hyperparameters, imbalance option, **threshold**) are chosen on the **validation** months only. The threshold is the score above which a transfer is flagged; it is chosen where the **cost** is lowest, not at 0.5.
- The **test** months are used **once**, at the end, for every detector at the same time (task 10.15). A result that is looked at and then "improved" is no longer a test.
- Metrics: precision, recall, **PR-AUC** (better than ROC-AUC when fraud is rare), cost in MAD, and scoring time per transfer.
- Every run is recorded in **MLflow** (free, local, SQLite, port 5000): settings, metrics, the model file. The best model is registered there with a version number; the scoring service loads a version, never "the latest" by accident.

### Descriptions for NLP
The generator (§21) gets realistic descriptions in French, English and Moroccan Darija written in Latin letters ("loyer décembre", "salaire", "flouss dyal lkra"). Some fraud has typical words (an urgent fee, a parcel, a prize), **but not all fraud, and some normal transfers use the same words**: otherwise the text would give the answer away and the result would only measure the generator. The report says plainly that the text result depends on how the descriptions were generated.

### Serving: scoring-service
- `scoring-service/` (Python, **FastAPI**), port 8085. `POST /internal/score` with the pre-check's fields (reference, accounts, amount, time); it reads the account's features from Redis, adds the request's own ones, and answers `{ score (0–1), flagged, modelVersion, featuresFresh }`.
- Same protection as the other internal calls: the service key (§6.2); only fraud-service may call it.
- Answers in **under 50 ms at p95** (measured with k6, like §14), so it could one day sit in the live path. If Redis is down it answers with `featuresFresh: false` and the request features only, never an error.

### Shadow mode in fraud-service
- A setting `fraud.model.mode`: `OFF` (default, nothing changes) or `SHADOW`. There is no `ACTIVE` in Phase 10: letting the model decide is a separate decision, taken after reading the shadow results.
- In `SHADOW`, fraud-service answers the pre-check **exactly as before**, then asks scoring-service **after** the answer, on a small separate thread pool (queue of 1,000; when full, the score is skipped and counted). So the model never adds time to a transfer and can never change its outcome. A circuit breaker and a 300 ms timeout protect the pool.
- Answers go into a new table `model_scores` (transfer_reference unique, model_version, score, flagged, features_fresh, latency_ms, created_at), next to `check_requests`. Skipped and failed calls are metrics (`model.shadow{result=scored|skipped|failed}`).
- **The shadow run**: transfers from generated customers' behaviour (with planted fraud) replayed through the real bank, as in task 9.8 but larger. Then rules and model are compared on the same real transfers with the cost model. This is the closest the project gets to "would it work in a real bank?"

### What Phase 10 hands to Phase 11
The lake with its tables, the batch and streaming feature code, the Redis feature store, the registered models in MLflow, scoring-service, shadow mode, and `docs/results/phase-10.md`: the comparison table (the PFE's main result), the skew and freshness measurements, Spark vs scikit-learn times, and what each detector misses.

---

## 23. Deep Learning, Graphs, NoSQL and Cloud (Phase 11)

Phase 11 follows the third trimester (deep learning, social networks, NoSQL databases, cloud computing). Phase 10 showed what classic ML does on single transfers; Phase 11 looks at what it can't see: **the order of a customer's transfers** (deep learning), **the network of who pays whom** (graphs), and it makes the whole system **explainable, monitored and deployable**. Everything stays free (§21 "Everything free"). Two modules are left out on purpose: IoT (a bank has no sensors; forcing it would look artificial) and Open Data (already used in Phase 9). Digital transformation frames the report (Phase 12).

### Docker comes in
WSL2 is installed since task 10.1, so Docker Desktop's engine can run (free for personal and education use). Phase 11 uses it for two reasons: the new databases (Neo4j, MongoDB) start in one line each, and the bank needs images to go to the cloud.
- **One image per service** (auth, ledger, fraud, notification, gateway, scoring-service), built from the jars with a small Java 17 runtime image; the frontend's production build (`npm run build`) served by **Caddy**, which also sends `/api` and `/auth` to the gateway (one address, so no CORS in production).
- **`deploy/compose.yaml`**: the whole bank (MySQL, RabbitMQ, the services, Caddy) in one command, `docker compose up`. The same secrets as §17, from a `.env` file that is never committed (`.env.example` lists the names). Locally, the one-click scripts of §17 stay the way to develop; compose is the way to deploy and to start the bank on a new machine.
- **`deploy/compose.data.yaml`**: Neo4j and MongoDB for Phase 11. Hadoop, Kafka and Spark stay in WSL as in Phase 10.
- Images are pushed to the **GitHub Container Registry** (free for a public repository) by GitHub Actions.

**New ports** (checked against the port map, added at task 11.1): Neo4j 7474 (browser) and 7687 (Bolt), MongoDB 27017, Caddy 8443 locally (443 in the cloud), Ollama 11434 (optional task).

### New data the models have never seen (hold-out 2)
Phase 10 used its test months once (task 10.15). Testing Phase 11's models on them again would not be fair: they are no longer unseen. So the generator (§21, same seed rules) produces **three new months after the old ones**, with two changes:
- **Fraudsters adapt**: the share of each pattern changes, structuring moves its amounts just under the thresholds the models learned, and a new pattern appears (FAKE_INVOICE: a regular recipient's "new account" receives one large payment). Real fraud changes like this, and a good model should degrade gracefully, not collapse.
- Normal behaviour shifts a little too (a salary raise, a new popular payee).
These months are **hold-out 2**, opened once, in task 11.17, for every detector of Phases 10 and 11. They also feed the drift monitoring (below).

### Deep learning (PyTorch, on the CPU)
- **Sequences**: each transfer is described by the last 20 transfers of its sending account (amount, time gap, new recipient or not, hour…), oldest first. The sequence ends **before** the transfer being judged (same leakage rule as §21).
- **LSTM**: reads the sequence and the current transfer and gives a fraud score. It can learn "three small tests, then a big one" without anyone writing that rule.
- **Autoencoder**: trained on normal transfers only, it learns to rebuild them; a transfer it rebuilds badly is unusual. Unsupervised, compared with Isolation Forest (§22).
- **CPU only**: this PC has no NVIDIA GPU, and the free cloud GPUs have usage limits (§21 rule). So the networks stay small, train on a sample measured first (time per epoch), and the report gives the training times. PyTorch is free (BSD licence).
- Same rules as §22: chosen on validation months, tracked in MLflow, scored with the cost model.

### Graphs: the network of who pays whom (social network analysis)
- **Neo4j Community** (free) with its **Graph Data Science** library (the free community edition). Accounts are nodes; `PAID` relationships between them carry the number of transfers, the total and the first and last date. Built from the lake's clean zone, month by month.
- Algorithms from the social networks course:
  - **Weakly connected components** and **Louvain communities**: groups of accounts that pay each other a lot; a mule ring is a small, dense group with money flowing out quickly.
  - **PageRank** and **degree**: accounts that collect from many others (a mule collects from many victims).
  - **Fan-in / fan-out over short windows**: many senders → one account → one exit account within hours.
- **Graph features** (community size, PageRank, number of distinct senders in 7 days, share of the community already confirmed as fraud) are computed **as of the end of the previous day**, so they never use the future, and are added to the best Phase 10 model. The report shows whether the network helps, and on which pattern (expected: MONEY_MULE).
- A Neo4j Browser picture of one planted mule ring goes into the report.

### NoSQL: three families, each where it fits
The course covers several kinds of NoSQL database. The project uses three, each for the job it is good at, and the report compares them:

| Family | Database | Used for | Why not MySQL |
|---|---|---|---|
| Key-value | Redis (Phase 10) | the latest features per account, read in under a millisecond | a scoring call can't wait for SQL joins |
| Graph | Neo4j | who pays whom, rings, paths | "accounts within 3 payments of this one" is a single query in a graph, many self-joins in SQL |
| Document | **MongoDB Community** (free) | one **case file** per flagged transfer: the transfer, its features, the model's reasons, the account's graph neighbourhood, the rules' answer | the content differs from case to case and is read as a whole; a fixed table would be half empty |

MySQL stays the bank's source of truth: money is never stored in NoSQL.

### Explanations (SHAP)
- scoring-service also returns the **top 3 reasons** of a score, from SHAP values (how much each feature pushed the score up or down), in plain words: "amount 8× the usual", "new recipient", "03:00 at night".
- Stored with the score in `model_scores` (a JSON column `reasons`) and in the MongoDB case file.
- The staff alert page (task 7.26) gets a "Model's view" panel: score, model version and the three reasons, from a new endpoint `GET /api/fraud/alerts/{id}/model-view` (EMPLOYEE, ADMIN; 404 when the transfer had no model score). Staff see why, without reading code.

### Monitoring and the feedback loop (MLOps)
- **Drift**: a Prefect job compares each new month with the training months: **PSI** (population stability index) per feature and for the score itself. PSI over 0.2 is a warning in the run and in the report. Run on hold-out 2's months it should notice that fraudsters adapted.
- **Feedback loop**: staff decisions (CONFIRMED_FRAUD, FALSE_POSITIVE) from the bank export (§21, pseudonymised) and new generated labels are added to the training data; a flow retrains the best model as a **challenger**.
- **Champion / challenger**: the challenger replaces the current model (the champion) only if it costs less on the latest validation month, **and the user agrees** (a model change is a decision, not a side effect). The old version stays in MLflow, so going back is one setting.

### Fairness check
A fraud model may flag one group much more often without a reason linked to fraud. With the data the project has (birth year → age band, city, customer segment), the check compares per group: flag rate, false-positive rate and recall. A large gap is explained or fixed (for example a feature that stands in for age) and written down. A check, not a full fairness study: the report says what it covers and what it doesn't.

### Hybrid mode: only if the shadow run says so
Phase 10 had only `OFF` and `SHADOW`. If the shadow run (task 10.18) showed the model to be cheaper than the rules, Phase 11 adds `fraud.model.mode = HYBRID`: **the rules decide as before, and the model may only raise an ALLOW to REVIEW** (a person looks), never block and never lower the rules' answer. That keeps the risk small: the worst a wrong model does is extra reviews. The model call then is in the live path, so it gets a 100 ms budget inside the pre-check's 300 ms (§9); past that, the rules' answer alone is used. If the shadow run did not show a gain, this task is skipped and the report says why.

### Cloud: a demo that costs nothing
- **Azure for Students**: credit for students with no card, through the school's email (the user creates the account; §21 allows student offers). One Linux VM runs `deploy/compose.yaml` (the bank, scoring-service, Caddy); Hadoop, Kafka, Neo4j and the training stay on the PC, which is where the big data work happens. The cloud copy is the demo the jury can open.
- **The credit is limited**, so: an Azure **budget alert** (email at 25 % and 75 % of the credit), **auto-shutdown** every night, and the VM **deallocated** (stopped and not billed for compute) between demos. A start script brings it back in a few minutes. The report gives the measured cost per day running.
- **HTTPS** by Caddy with a free Let's Encrypt certificate on the VM's free Azure DNS name (`<name>.<region>.cloudapp.azure.com`); only ports 443 and 80 (for the certificate) open to everyone, SSH by key only.
- **Demo data only**: the cloud bank holds generated customers, never a real person's data.

### Local assistant (optional, last)
If time is left: **Ollama** (free) with a small open model (free licence, chosen at the task) on this PC writes a short summary of a case file for staff ("3 transfers to new recipients within 20 minutes, 8× the usual amount, the receiving account belongs to a 5-account ring"). Only facts from the case file go in, and the summary is shown as a draft next to the facts, never as a decision. On a CPU it takes some seconds: fine for a summary, not for the pre-check. Skipped if the PC is too slow or time is short; nothing else depends on it.

### What Phase 11 hands to Phase 12
The second comparison table (on hold-out 2: rules, Phase 10's best, LSTM, autoencoder, graph-enhanced model, hybrid if built), the drift results, the fairness check, the NoSQL comparison, the cloud demo address and its cost, and `docs/results/phase-11.md`.

---

## 24. The PFE: Report, Slides and Defense (Phase 12)

Phases 1–11 built the work; Phase 12 turns it into a master's final project the jury can read, see and question. Everything stays free (§21 "Everything free").

### The report is the user's own writing
A PFE certifies what the **student** can do. So the report's text, its reasoning and its conclusions are written by the user. Claude's part: explaining, checking numbers against the results, reviewing drafts (clarity, structure, missing steps), making figures from the result files, and playing the jury. **Before writing starts, the user reads the school's rules on AI tools** and follows them, including any required statement of how AI was used. If the rules say nothing, the report says plainly in its introduction which tools helped and how.

### One source for every number
Every number, table and chart in the report and the slides comes from **one script** (`report/build_figures.py`) that reads `docs/results/` and MLflow and writes `report/figures/` (PNG/PDF charts and LaTeX tables). Nothing is copied by hand. If a result changes, the script runs again and the report follows. A check lists every number in the report's text and compares it with the script's output.

### Tools (all free)
- **The school's template first**, in whatever format it gives. If there is none: **LaTeX** with MiKTeX on this PC (free; not Overleaf's free plan, whose compile time limit a long report can pass), in `report/`.
- **Zotero** (free) for references; BibTeX export into the report.
- **draw.io** (diagrams.net desktop, free) for architecture diagrams, saved as `.drawio` plus PDF in `report/diagrams/`.
- **Slides**: LaTeX Beamer, or LibreOffice Impress if the school prefers PowerPoint-like files (it reads and writes `.pptx`).
- **Language**: the one the school asks for (usually French for the report), with the abstracts the school requires (often French, English and Arabic).

### Report outline (to adapt to the school's template)
1. **General introduction**: digital transformation in banking (the module), fraud as a cost, the question of the PFE, the contributions, the plan.
2. **Context and objectives**: card and transfer fraud in Morocco and in general, what a bank needs (catch fraud, few false alarms, fast answers, explain decisions, protect personal data), the method and the planning (a Gantt chart of the real phases and dates, from `git log`).
3. **State of the art**: rule-based detection, classic ML on tables, imbalance, deep learning on sequences, graph-based detection, streaming architectures, explainability. Each part ends with what the project takes from it.
4. **The banking platform** (Phases 1–8), short: architecture, double-entry ledger, the fraud service and its rules, events, tests and load results. It shows the models run on a real system, not on a CSV file.
5. **The data**: why generated data, calibration from open data, the fraud patterns, privacy, exploration and statistical tests (Phase 9).
6. **The big data architecture**: WSL2, HDFS lake, Kafka bridge and replayer, Spark batch and streaming features, the feature store, training/serving skew (Phase 10).
7. **Models and experiments**: the detectors, the fair-comparison rules, the cost model, results on the test months, then on hold-out 2 with adapted fraud, deep learning, graphs (Phases 10–11).
8. **Production**: scoring-service, shadow mode (and hybrid if built), explanations, drift, feedback loop, fairness, cloud demo (Phases 10–11).
9. **Conclusion and perspectives**: the answer to the question with its numbers, the limits (generated data above all), what a real bank would do next.
- Annexes: the data contract, the feature list, the full result tables, the BPMN diagrams, the privacy table.

### State of the art: only real, read sources
Every reference in the report is one the user found and read (at least its abstract, method and results), and is in Zotero with a link or DOI. Claude may suggest where to search (Google Scholar, arXiv, publishers' sites) and explain a paper the user brings, but **never adds a reference from memory**: a reference that doesn't exist, or doesn't say what the report claims, is one of the worst things a jury can find.

### The defense
- **Length**: the school's (often 20 minutes of talk, then questions). About one slide per minute.
- **Slides**: the problem, the platform in one picture, the data, the architecture, the main result tables, one live demo, the limits, the conclusion. Numbers from `report/figures/`.
- **Demo with three safety nets**: the cloud demo (§23) started that morning; the bank on the laptop with compose as the first fallback; the 5-minute video (task 8.5, updated) as the last. The demo follows a written script and is timed.
- **Questions**: a list of likely jury questions with short answers (why generated data, why these metrics, leakage, imbalance, why not deep learning everywhere, cost model choices, privacy, what if fraudsters adapt, scalability, ethics). Mock defenses with Claude as the jury.
- After the defense, the cloud VM is deallocated (§23) and the repository gets a `v1.0` tag.
