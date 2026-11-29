# Bank Management — Ledger & Payments Engine

Java 17 · Spring Boot 4 · MySQL 8 · RabbitMQ · React (optional)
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
- Cards, loans, multi-currency transfers, foreign exchange, scheduled transfers, beneficiaries (see §15 Stretch goals).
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
| Sync calls | Spring HTTP interface clients (`@HttpExchange` on `RestClient`) + Resilience4j (timeout, circuit breaker). Not OpenFeign: it is in maintenance mode |
| Gateway | Spring Cloud Gateway (WebFlux variant). Rate limiting: a small custom `GlobalFilter` using Bucket4j in memory (Bucket4j has no ready-made gateway filter) |
| Scheduling | `@Scheduled` + ShedLock (MySQL) |
| Observability | Actuator, Micrometer metrics, Micrometer Tracing exported to Zipkin, Boot's structured logging with correlation id |
| API docs | springdoc-openapi 3.x (the line for Boot 4), Swagger UI per service |
| Tests | JUnit 5, AssertJ, Mockito, MockMvc, WireMock, Awaitility, real MySQL test schemas |
| Load tests | k6 |
| Frontend (optional) | React + Vite, MUI, RTK Query, React Hook Form + zod |
| Build | Maven multi-module |

Not used on purpose in v1: Eureka and Config Server (fixed URLs and environment variables are enough for 4 services), Tailwind (conflicts with MUI), H2 (does not run MySQL migrations faithfully).

### Spring Boot 4 notes

- **Check the versions on start.spring.io** before Phase 0. Keep Boot, Spring Cloud and springdoc versions matched, and let the parent POM / BOMs manage library versions instead of pinning them by hand.
- Boot 4 is **modular**: many auto-configurations need their own starter (for example `spring-boot-starter-flyway`, plus `flyway-mysql` for MySQL). If a feature silently "does nothing", check the starter first.
- **Jackson 3**: the main package is now `tools.jackson…`. The annotations (`@JsonProperty`…) keep the `com.fasterxml.jackson.annotation` package. Many blog posts still show Jackson 2 code.
- The gateway starter is `spring-cloud-starter-gateway-server-webflux`.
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
2. Locks the **customer** accounts involved (`SELECT … FOR UPDATE`) **ordered by account id** to prevent deadlocks. This must be the first database statement of the transaction (see §5.2).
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
3. If two identical requests race, the second one fails on the unique key, its transaction rolls back (so no money moves twice), and it returns the stored response of the first one.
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
- **No stale entities.** Set `spring.jpa.open-in-view=false`. Inside the posting transaction, load accounts **only** through the locking query. If an account could already be in the persistence context, call `entityManager.refresh(account, LockModeType.PESSIMISTIC_WRITE)`. Otherwise Hibernate can hand back the old object with the old balance even though the row is locked.
- Accounts also have `@Version` so that non-posting updates (limits, closing) can't overwrite each other.
- **Phase 6 experiment**: switch to optimistic locking with retry, run the load test on a "hot" account, and compare the results.
- Daily limits are checked **after** the source account is locked, so two parallel transfers can't both slip under the limit.

### 5.3 Freezes (debit block)

A freeze **blocks outgoing money only**. Incoming credits, refunds and reversals still work.

```
account_freezes: type (MANUAL | FRAUD | NEGATIVE_BALANCE), reason, external_ref, created_by, released_at, released_by
```

- An account is frozen while it has **at least one** unreleased freeze.
- Releasing one freeze does not release the others.
- Events: `account.frozen` is written for **every** new freeze. `account.unfrozen` is written only when the **last** active freeze is released, so it is never sent while the account still can't send money. Both use the freeze as the aggregate (`account_freeze:{id}`, version 1 = created, 2 = released).
- `FRAUD` freezes are linked to the alert id (`external_ref`). Resolving the alert as FALSE_POSITIVE releases exactly that freeze.
- `NEGATIVE_BALANCE` is added automatically when a bank-initiated correction (a reversal) pushes the balance below `−overdraftLimit`. It is released automatically when the balance recovers (any posting that brings it back to `≥ −overdraftLimit`). Both happen inside `PostingService`, in the posting's own transaction, and write the usual `account.frozen` / `account.unfrozen` events. There is at most one active `NEGATIVE_BALANCE` freeze per account.

### 5.4 Transactional outbox (every producer)

```
outbox_events: event_id (UUID, unique), aggregate_type, aggregate_id, aggregate_version,
               event_type, routing_key, payload JSON, status (PENDING|SENT|FAILED),
               attempts, next_attempt_at, created_at, sent_at
```

- The event row is inserted in the same transaction as the business change.
- A publisher runs every second: `SELECT … WHERE status='PENDING' AND next_attempt_at <= now ORDER BY id LIMIT 100 FOR UPDATE SKIP LOCKED`, publishes with **publisher confirms**, and marks the rows SENT only after the broker confirms.
- Failures use exponential backoff. After 10 attempts the row becomes FAILED and an error is logged and counted in metrics.
- Delivery is **at least once**, so consumers must deduplicate.

### 5.5 Event envelope

```java
public record EventEnvelope<T>(
    UUID eventId,
    String eventType,        // "TransferCompleted"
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
3. For state copies (like the user directory), ignore events whose `aggregateVersion` is older than the stored one.

### 5.6 Scheduled jobs

Every job is protected by **ShedLock** and is safe to run twice (idempotent through `source_ref`).

### 5.7 Audit log

`audit_log (actor_id, actor_role, action, target_type, target_id, details JSON, ip, created_at)` in auth-service and ledger-service. It's written in the same transaction as the action, for every staff action: KYC decisions, freezes, cash operations, approvals, reversals, limit changes, role changes.

---

## 6. Security

### 6.1 Tokens

- **Access token**: JWT signed with **RS256**, valid 10 minutes. Claims: `sub` (userId), `email`, `roles`, `iat`, `exp`, `jti`, and `pwdChange: true` when the user must change a temporary password. With that claim, the shared JWT converter grants **no roles**, so only `/auth/change-password` works.
- auth-service holds the **private key** and publishes the public key at `GET /.well-known/jwks.json`.
- The **gateway and every service** validate the token themselves (`spring-boot-starter-oauth2-resource-server`, `jwk-set-uri`). No service trusts identity headers from anyone.
- **Refresh token**: random 256-bit value, stored as SHA-256 hash, valid 7 days, sent as an `httpOnly; Secure; SameSite=Strict; Path=/auth` cookie.
- **Rotation with reuse detection**: each refresh revokes the old token and issues a new one in the same `family_id`. If a revoked token is used again, the **whole family is revoked** (it was probably stolen).
- Accepted trade-off: after a lock or role change, an existing access token stays valid until it expires (at most 10 minutes).

### 6.2 Service-to-service calls

- Internal endpoints live under `/internal/**`. The gateway **denies** this path.
- The caller sends `X-Service-Name` + `X-Service-Key`. Each callee has its own list of allowed callers and keys (environment variables), so a leaked key only opens what that one caller may access.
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
- Login protection: after 5 consecutive failures, the account is locked for 15 minutes. **Plus** a per-IP limit of 20 login attempts per minute at the gateway, so an attacker can't lock everyone.
- Accessing another user's resource returns **404**, not 403, so nobody can probe which ids exist.
- `GET /api/accounts/lookup` is rate limited (20 per minute per user) and never returns a balance.
- National ID: stored **encrypted** (AES-GCM) plus an **HMAC** column for the uniqueness check. Keys come from environment variables and are never committed.
- PII (email, national ID, account number) is masked in logs.
- Password-reset emails are sent **directly by auth-service**. The raw reset token never goes through RabbitMQ or any other database.
- Changing or resetting a password revokes all refresh tokens.

---

## 7. Auth Service (8081, auth_db)

### Data model

**users**: id, first_name, last_name, email (unique), password_hash, phone (unique), national_id_enc, national_id_hmac (unique), date_of_birth, language (`FR`|`EN`), role, status (`ACTIVE`|`LOCKED`|`DISABLED`), kyc_status (`PENDING`|`VERIFIED`|`REJECTED`), kyc_note, kyc_reviewed_by, kyc_reviewed_at, failed_login_attempts, locked_until, last_login_at, must_change_password (default false; true for staff and the seeded admin), version, created_at, updated_at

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
| GET / PUT | `/api/users/me` | Logged in | After KYC is VERIFIED, name and date of birth are read-only |
| GET | `/api/users/{id}` | EMPLOYEE, ADMIN | |
| POST | `/api/users/search` | EMPLOYEE, ADMIN | Filters: query, role, status, kycStatus |
| PUT | `/api/users/{id}/kyc` | EMPLOYEE, ADMIN | `VERIFIED` or `REJECTED` + note (note required on reject) |
| PUT | `/api/users/{id}/role` | ADMIN | Not on yourself |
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
  status            VARCHAR(20)   NOT NULL,   -- PENDING_APPROVAL | COMPLETED | REJECTED | FAILED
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

**Accounts**

| Method | Path | Access | Notes |
|---|---|---|---|
| POST | `/api/accounts` | CUSTOMER | Body `{ productCode }`. Balance starts at 0 (money only comes in through deposits or transfers) |
| POST | `/api/accounts/for-user/{userId}` | EMPLOYEE | Same, for a customer |
| GET | `/api/accounts/my` | CUSTOMER | |
| GET | `/api/accounts/{id}` | Owner, EMPLOYEE, ADMIN | Includes `frozen` and the active freezes (staff only) |
| GET | `/api/accounts/{id}/statement?from&to&page&size` | Owner, staff | Postings with `balanceAfter` |
| GET | `/api/accounts/{id}/statement/export?from&to` | Owner, staff | CSV, oldest first. `from` and `to` required, at most 366 days. Cells starting with `= + - @` get a leading `'` (formula injection) |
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
| GET | `/api/admin/stats?days=30` | ADMIN: accounts per product and status, transfers per status (count and total), volume of COMPLETED transfers per bank day (by `completed_at`, zero-filled, 1–366 days) |

### 8.4 Business rules

**Opening an account**
- Calls `auth /internal/users/{id}/summary`. The user must be ACTIVE and KYC VERIFIED. If auth is down → `503` (fail closed).
- In Phases 1–2, before auth-service exists, a `dev`-profile stub of the same client interface answers ACTIVE + VERIFIED.
- The product must be active, and the user must be below `max_accounts_per_user` for it.
- Limits and overdraft are **copied from the product** at opening. Fee and interest rate are **read from the product** when the monthly job runs (documented choice).
- `owner_display_name` is stored as a masked snapshot.

**Customer debits** (withdrawal, outgoing transfer, fee)
- Account ACTIVE, not frozen, and `balance − amount ≥ −overdraft_limit`.

**Credits**
- Account ACTIVE (frozen accounts can receive money). Credits to CLOSED accounts are rejected.

**Cash desk**
- Amount > 0, at most 2 decimals, at most 1,000,000.
- **Four-eyes rule**: amounts ≥ 50,000 create a `PENDING_APPROVAL` operation. A **different** employee or an admin approves it, and only then is it posted. Pending operations expire after 24 h.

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

**Held transfers**
- `fraud.alert.resolved` with `FALSE_POSITIVE` → run step 6 for the held transfer (it may still FAIL).
- `CONFIRMED_FRAUD` → `REJECTED`.
- A job retries the fraud check every minute for `FRAUD_UNAVAILABLE` holds.
- Holds expire after 48 h → `EXPIRED`. The customer can cancel a hold.
- Every status change publishes an event, so the customer gets notified.

### 8.6 Scheduled jobs

| Job | When | What |
|---|---|---|
| Daily balance snapshot | Every day 00:05 | For each customer account, yesterday's closing balance = `balance_after` of the **last posting before midnight** (Casablanca time, ordered by `created_at, id`), or the previous snapshot if there was no posting. Never the current balance, which may already include postings made after midnight. Missing days are backfilled the same way |
| Monthly fee | 1st of month 02:00 | Post FEE (`source_ref = {accountId}:{yyyy-MM}`). If the account can't afford it, the fee is **waived** and logged |
| Monthly interest | 1st of month 02:30 | Interest = Σ(positive daily closing balance × rate / 100 / 365) over the month, rounded HALF_EVEN to 2 decimals. Posted only if > 0 |
| Hold expiry | Every 5 min | ON_HOLD past `hold_expires_at` → EXPIRED |
| Fraud recheck | Every minute | Holds with reason `FRAUD_UNAVAILABLE` |
| Reconciliation | Every day 03:00 + on demand | See 8.7 |
| Cleanup | Every day 04:00 | Expired idempotency records, sent outbox rows older than 7 days |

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

### 8.8 Events produced
`account.opened`, `account.frozen`, `account.unfrozen`, `account.closed`, `cash.completed`, `transfer.completed`, `transfer.held`, `transfer.rejected`, `transfer.failed` (also used for EXPIRED and CANCELLED, with a `code`), `reconciliation.failed`

### 8.9 Events consumed
`fraud.alert.raised` (CRITICAL → add a FRAUD freeze, idempotent by alert id), `fraud.alert.resolved` (release the freeze, then execute or reject the held transfer)

---

## 9. Fraud Service (8083, fraud_db)

### Data model

- **fraud_rules**: id, code (unique), name, type, parameters JSON, weight (1–100), enabled, version, timestamps
- **check_requests**: every pre-check received: transfer_reference, user_id, from_account_id, to_account_id, amount, decision, score, created_at. Indexed on `(from_account_id, created_at)`
- **transfer_outcomes**: from ledger events: transfer_reference, from/to account, amount, status (COMPLETED | FAILED | REJECTED), occurred_at
- **fraud_alerts**: id, reference, user_id, account_id, transfer_reference, triggered_rules, risk_score, severity, decision, status (`OPEN`|`INVESTIGATING`|`CONFIRMED_FRAUD`|`FALSE_POSITIVE`), customer_response, assigned_to, resolution_notes, resolved_at, timestamps
- Plus: outbox_events, processed_events

### Rules (seeded)

| Code | Condition | Weight | Data source |
|---|---|---|---|
| HIGH_AMOUNT | amount ≥ 20,000 | 40 | Request |
| VELOCITY | more than 5 pre-checks from the same account in 10 min | 50 | `check_requests` (written synchronously, so it's never stale) |
| NEW_DESTINATION | no COMPLETED transfer from→to before, and amount ≥ 3,000 | 30 | `transfer_outcomes` |
| NIGHT_ACTIVITY | 00:00–05:00 Casablanca time and amount ≥ 2,000 | 20 | Request |
| REPEATED_FAILURES | 3 or more FAILED/REJECTED in the last hour | 30 | `transfer_outcomes` |

**Score** = sum of weights, capped at 100.

| Score | Decision | Severity |
|---|---|---|
| < 50 | ALLOW | — (no alert) |
| 50–64 | REVIEW | MEDIUM |
| 65–79 | REVIEW | HIGH |
| ≥ 80 | BLOCK | CRITICAL |

Rules are cached for 60 seconds and the cache is cleared on any rule change.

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

### Rules of the workflow
- The pre-check must answer in under 300 ms (the caller times out at 800 ms).
- Alerts are created for REVIEW and BLOCK.
- CRITICAL alerts publish `fraud.alert.raised` → ledger adds a FRAUD freeze.
- `DENIED_BY_CUSTOMER` raises the alert to CRITICAL (and freezes the account).
- Resolving publishes `fraud.alert.resolved` with the outcome and transfer reference.
- On `transfer.completed` with `fraudDecision = UNCHECKED`, the rules run again after the fact and may raise an alert (asynchronous review).

### Events
Produced: `fraud.alert.raised`, `fraud.alert.resolved`
Consumed: `transfer.completed`, `transfer.failed`, `transfer.rejected` (→ `transfer_outcomes`)

---

## 10. Notification Service (8084, notification_db)

A pure consumer. It makes **no synchronous calls**. It keeps a local copy of what it needs.

### Data model
- **user_directory**: user_id, email, first_name, language, role, status, aggregate_version. Fed by `user.*` events
- **notifications**: id, user_id, type, title, message, link, read_at, created_at
- **email_deliveries**: id, notification_id, to_email, status (`PENDING`|`SENT`|`FAILED`), attempts, next_attempt_at, last_error
- **notification_preferences**: user_id + type (unique), in_app, email
- **processed_events**

### Rules
- Every event from the catalogue (§11) maps to a template (Thymeleaf, FR and EN, chosen from `language`).
- Security types (`PASSWORD_CHANGED`, `FRAUD_ALERT`, `ACCOUNT_FROZEN`) can't have both channels disabled.
- Emails: SMTP (Mailtrap in development), 3 retries with backoff, then FAILED. The in-app copy always stays.
- Staff notifications: new KYC to review (`user.registered`), cash operation waiting for approval, fraud alert assigned, reconciliation failed.
- Notifications older than 90 days are deleted nightly.

### Endpoints

| Method | Path | Access |
|---|---|---|
| GET | `/api/notifications/my?unreadOnly&type&page` | Logged in |
| GET | `/api/notifications/my/unread-count` | Logged in |
| PUT | `/api/notifications/{id}/read` · `/api/notifications/read-all` | Owner |
| GET / PUT | `/api/notifications/preferences` | Logged in |
| POST | `/api/notifications/stream-ticket` | Logged in → one-time ticket valid 30 s |
| GET | `/api/notifications/stream?ticket=` | SSE (the ticket replaces the JWT in the URL) |
| POST | `/api/notifications/broadcast` | ADMIN, to everyone or one role (uses `user_directory`) |

---

## 11. Event Catalogue

Exchange: `banking.events` (topic, durable). Dead-letter exchange: `banking.dlx`.
Each consumer queue retries 3 times with backoff, then goes to its `.dlq`.

| Routing key | Producer | Consumers | Payload |
|---|---|---|---|
| `user.registered` | auth | notification | userId, email, firstName, language, role |
| `user.updated` | auth | notification | userId, email, firstName, language |
| `user.status-changed` | auth | notification | userId, oldStatus, newStatus |
| `user.kyc-changed` | auth | notification | userId, kycStatus, note |
| `user.password-changed` | auth | notification | userId |
| `account.opened` | ledger | notification | accountId, userId, accountNumber (masked), productCode |
| `account.frozen` / `account.unfrozen` | ledger | notification | accountId, userId, freezeType |
| `account.closed` | ledger | notification | accountId, userId |
| `cash.completed` | ledger | notification | operationRef, accountId, userId, type, amount, currency |
| `transfer.completed` | ledger | notification, fraud | transferRef, userId, fromAccountId, toAccountId, toUserId, amount, currency, fraudDecision |
| `transfer.held` | ledger | notification | transferRef, userId, holdReason |
| `transfer.rejected` | ledger | notification, fraud | transferRef, userId, fromAccountId, toAccountId, amount |
| `transfer.failed` | ledger | notification, fraud | transferRef, userId, fromAccountId, toAccountId, amount, code |
| `fraud.alert.raised` | fraud | ledger, notification | alertId, userId, accountId, transferRef, severity |
| `fraud.alert.resolved` | fraud | ledger, notification | alertId, accountId, transferRef, outcome |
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
| 409 | `CONFLICT`, `IDEMPOTENCY_KEY_REUSED`, `ALREADY_REVERSED`, `INVALID_STATE`, `DUPLICATE` |
| 415 | `UNSUPPORTED_MEDIA_TYPE` |
| 422 | `INSUFFICIENT_FUNDS`, `DAILY_LIMIT_EXCEEDED`, `PER_TRANSFER_LIMIT_EXCEEDED`, `ACCOUNT_FROZEN`, `ACCOUNT_CLOSED`, `TRANSFER_REJECTED` |
| 429 | `RATE_LIMITED` |
| 500 | `INTERNAL_ERROR` |
| 503 | `SERVICE_UNAVAILABLE` |

A 500 means **the server** broke, never the client. Client mistakes that Spring detects before our code runs get a 4xx with the same body: unreadable JSON, a wrong type (`?size=abc`, `/transfers/abc`), a missing parameter or header → `400 VALIDATION_FAILED`; unknown path → `404`; wrong method → `405`; wrong `Content-Type` → `415`.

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

Target: at least 80% line coverage on ledger domain and service classes (JaCoCo).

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

### Metrics to add (Micrometer)
`transfers_total{status}`, `transfer_duration_seconds` (histogram), `fraud_check_duration_seconds`, `fraud_fallback_total`, `outbox_pending` (gauge), `outbox_publish_lag_seconds`, `lock_wait_seconds`, HikariCP pool metrics.

### Experiments (keep the results in `docs/results/`)

| # | Change | Question |
|---|---|---|
| 1 | Baseline: pessimistic locking, pool size 10 | Starting numbers |
| 2 | HikariCP pool 10 → 20 → 40 | Where does a bigger pool stop helping? |
| 3 | Remove `idx_account_time`, then add it back | How much does the index matter for statements? |
| 4 | Optimistic locking + retry | Better or worse on the hot account? |
| 5 | Java 21 + `spring.threads.virtual.enabled=true` | Effect on throughput and latency |
| 6 | Outbox batch size 100 → 500 | Effect on publish lag |

### Results template

| Run | Scenario | VUs | Throughput (req/s) | p50 | p95 | p99 | Errors | Reconciliation |
|---|---|---|---|---|---|---|---|---|
| 1 | random | 200 | | | | | | |

---

## 15. Frontend (optional, Phase 7)

React + Vite, MUI, RTK Query, React Hook Form + zod. Talks only to the gateway.

- **Customer**: Login, Signup, Dashboard (accounts and balances), Statement, New transfer, Transfer details, Alerts ("Was this you?"), Notifications, Profile.
- **Back office**: KYC queue, Customer search, Cash desk + approvals, Held transfers / fraud alerts, Freezes, Reconciliation runs, Products.
- The access token lives **in memory only**. The refresh token is the httpOnly cookie (`withCredentials: true`).
- On a 401, call `/auth/refresh` **once** (concurrent requests wait for that same call), then retry. If the refresh fails → logout.
- **Idempotency key**: create a UUID when the user presses Send. Reuse it **only** for automatic retries after a network error or 5xx. After any final answer (success or 4xx), the next submission gets a new key.
- Money is always shown with `Intl.NumberFormat` and the account currency.

---

## 16. Project Structure

```
bank-management/
  pom.xml                     parent POM (Java 17, Spring Boot 4, Spring Cloud BOM)
  common/
    common-core/              Money, ErrorCode, EventEnvelope + event records (no Spring Web)
    common-web/               exception handler, error body, service-key filter & HTTP client interceptor, idempotency helper
  gateway/                    uses common-core only (it is reactive, not servlet)
  auth-service/
  ledger-service/
  fraud-service/
  notification-service/
  frontend/
  load-tests/                 k6 scripts
  docs/
    DESIGN.md
    adr/                      one short file per decision
    results/                  load-test results
  .env.example                every secret name, no values
```

---

## 17. Local Setup (no containers)

**Prerequisites**: JDK 17, Maven 3.9+, MySQL 8, RabbitMQ (management plugin on), Zipkin (`java -jar zipkin.jar`), Node 20 (frontend only).

```sql
CREATE DATABASE auth_db;
CREATE DATABASE ledger_db;
CREATE DATABASE fraud_db;
CREATE DATABASE notification_db;
-- one MySQL user per service, with rights only on its own schema (and its *_test schema)
```

**Secrets** (environment variables, never committed): DB passwords, JWT private key path, AES and HMAC keys, service keys, SMTP credentials, initial admin password.

**Time zone**: every `DATETIME` column holds **UTC**, whoever writes it. Hibernate gets `hibernate.jdbc.time_zone: UTC`, and every datasource URL ends with `?connectionTimeZone=UTC`, so plain JDBC (`JdbcTemplate`) writes UTC too. Without the URL setting the driver used the JVM's zone, and the same moment was stored one hour apart depending on the writer. The bank's business day (Casablanca) is applied in Java, never stored.

**Seed data**:
- Flyway SQL seeds products CURRENT and SAVINGS, the system accounts plus the opening equity entry, and the 5 fraud rules.
- The first ADMIN user is created by a startup `ApplicationRunner` in auth-service (only if no admin exists yet). Plain SQL can't do it, because the password comes from an environment variable and must be BCrypt-hashed in Java. It must be changed at first login.

**Start order**: MySQL → RabbitMQ → Zipkin → auth → ledger → fraud → notification → gateway → frontend.

**Demo data**: `ledger-service` profile `demo` creates 1,000 verified customers with accounts and starting deposits (used by the load tests).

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
| **7. Frontend** | 1.5 | Optional React app | Full demo: signup → KYC → deposit → transfer → fraud hold → resolve |
| **8. Polish** | 0.5 | README with diagram, ADRs, Swagger descriptions, demo video | Someone else can run it from the README |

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
