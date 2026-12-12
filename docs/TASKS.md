# Bank Management — Task List

Small steps from an empty folder to the finished project.
Every task points to the sections of [DESIGN.md](DESIGN.md) it implements (`§8.5` = DESIGN.md section 8.5).

## How to use this file

- In a new conversation, say: **"Do task 1.12"** (or "explain task 1.12 before we start").
- Do **one task at a time**, in order. Each task should take a few hours at most.
- A task is finished only when its **Done when** line is true and `mvn verify` passes.
- When a task is done, change its `[ ]` to `[x]` and commit with a message like `task 1.12: PostingService`.
- If a task turns out to be too big, split it here (1.12a, 1.12b) before coding.
- If coding shows that DESIGN.md is wrong, fix DESIGN.md first, then the code.

## Progress

| Phase | Tasks | Status |
|---|---|---|
| 0. Setup | 0.1 – 0.8 | ☑ |
| 1. Ledger core | 1.1 – 1.28 | ☑ |
| 2. Prove it | 2.1 – 2.12 | ☑ |
| 3. Security | 3.1 – 3.14 | ☑ |
| 4. Events | 4.1 – 4.15 | ☑ |
| 5. Fraud | 5.1 – 5.11 | ☑ |
| 6. Measure | 6.1 – 6.12 | ☑ |
| 7. Frontend | 7.1 – 7.30 | ☐ |
| 8. Polish | 8.1 – 8.5 | ☐ |

---

# Phase 0 — Setup

### [x] 0.1 Install and check the tools
- Install JDK 17, Maven 3.9+, MySQL 8, an IDE (IntelliJ or VS Code with Java extensions), Git.
- RabbitMQ (with Erlang), Zipkin, k6 and Node 20 can wait until their phases.
- **Done when:** `java -version`, `mvn -v`, `mysql --version` and `git --version` all print the expected versions.

### [x] 0.2 Git repository and basic files
- `git init` in the project folder.
- `.gitignore` (Maven `target/`, IDE files, `.env`, `*.pem`, `*.key`, `node_modules/`).
- `README.md` stub (one paragraph + link to `docs/DESIGN.md`).
- `.env.example` listing every secret name with no values (DB passwords, key paths, SMTP, service keys, admin password). **Refs:** §17
- **Done when:** first commit exists and contains no secrets.

### [x] 0.3 Choose the versions
- On start.spring.io, check the latest Spring Boot 4.x, the matching Spring Cloud release train and the springdoc-openapi version for Boot 4.
- Write them in `docs/VERSIONS.md` with the date.
- **Refs:** §2 (Spring Boot 4 notes)
- **Done when:** VERSIONS.md lists Boot, Spring Cloud, springdoc, Resilience4j, ShedLock, Bucket4j versions.

### [x] 0.4 Parent POM (multi-module)
- Root `pom.xml`: packaging `pom`, Java 17, Spring Boot parent 4.x, Spring Cloud BOM in `dependencyManagement`.
- Modules for now: `common/common-core`, `common/common-web`, `ledger-service`.
- Plugins: compiler (`release 17`), surefire, JaCoCo (no threshold yet).
- **Refs:** §16
- **Done when:** `mvn -q validate` succeeds from the root.

### [x] 0.5 common-core module
- `Money` record (`BigDecimal amount`, `String currency`) with validation: scale ≤ 2, not null, helpers `plus`, `minus`, `isNegative`.
- `ErrorCode` enum with every code from §12 and its HTTP status.
- `BusinessException` (carries an `ErrorCode`) and a few subclasses (`NotFoundException`, `ConflictException`…).
- `EventEnvelope<T>` record. **Refs:** §5.5, §12
- No Spring Web dependency in this module.
- **Done when:** unit tests for `Money` pass (scale, negative, add/subtract, equality ignores trailing zeros or not, as you decide and document).

### [x] 0.6 common-web module
- Error body record (`code, message, timestamp, path, correlationId, errors[]`).
- `GlobalExceptionHandler` (`@RestControllerAdvice`): `BusinessException`, validation errors → 400 with `errors[]`, unknown → 500 without leaking details.
- Correlation-id filter: read `X-Correlation-Id` or create one, put it in the MDC and the response header.
- A small `Mask` helper (in common-core) for email, national ID and account number, and the rule "never log these unmasked".
- **Refs:** §12, §6.4 (PII in logs)
- **Done when:** the module compiles; it gets tested inside ledger-service in 0.8.

### [x] 0.7 MySQL schemas and users
- Script `docs/sql/01-create-databases.sql`: `ledger_db`, `ledger_test` (others later), one user `ledger_user` with rights on those two only.
- Run it locally.
- **Refs:** §17
- **Done when:** you can connect as `ledger_user` to both schemas and not to others.

### [x] 0.8 ledger-service skeleton
- Spring Boot app with starters: web (MVC), data-jpa, validation, flyway (+ `flyway-mysql`), mysql driver, actuator, springdoc, security.
- `application.yml`: datasource from env variables, `spring.jpa.open-in-view=false`, `hibernate.ddl-auto=validate`, JDBC time zone UTC, business zone `Africa/Casablanca` as a custom property.
- Profiles: `dev` and `test` (test uses `ledger_test`).
- Empty migration `V1__init.sql` (or start 1.1 directly).
- Temporary security config that permits everything (replaced in 1.6).
- One `@SpringBootTest` context-load test and one MockMvc test that proves the error body format.
- **Done when:** `mvn verify` passes, the app starts, `/actuator/health` is UP, Swagger UI opens.

---

# Phase 1 — Ledger Core

### [x] 1.1 Migration: products and accounts
- Flyway `V1__products_accounts.sql`: `account_products`, `ledger_accounts`, `account_number_seq`.
- **Refs:** §8.1
- **Done when:** the app starts and the tables exist with all constraints.

### [x] 1.2 Migration: journal and postings
- `V2__journal.sql`: `journal_entries`, `postings` (with `chk_direction`, nullable `balance_after`).
- **Refs:** §8.1
- **Done when:** tables exist; inserting a posting with amount 0 fails at the database level.

### [x] 1.3 Migration: the other ledger tables
- `V3__operations.sql`: `transfers`, `cash_operations`, `account_freezes`, `daily_balances`, `idempotency_records`, `reconciliation_runs`, `outbox_events`, `processed_events`, `audit_log`, `shedlock`.
- **Refs:** §5.1, §5.4, §5.7, §8.1
- **Done when:** the app starts with `ddl-auto=validate` (entities come later, so it only needs to start).

### [x] 1.4 Migration: seed data
- `V4__seed.sql`: products CURRENT and SAVINGS, the 4 system accounts, the `OPENING_EQUITY` entry with its 2 postings (`balance_after` NULL).
- **Refs:** §4 (System accounts), §17
- **Done when:** a SQL query shows the opening entry is balanced.

### [x] 1.5 Entities and repositories: products and accounts
- JPA entities `AccountProduct`, `LedgerAccount` (enums stored as strings, `@Version`).
- `LedgerAccountRepository.findAllByIdInForUpdate(ids)` with `@Lock(PESSIMISTIC_WRITE)` and `ORDER BY id`.
- **Refs:** §5.2, §8.1
- **Done when:** a repository test (on `ledger_test`) loads the seeded products and system accounts.

### [x] 1.6 Dev auth stub and security config
- A `CurrentUser` abstraction (`userId`, `roles`) used by all services code — never read headers in controllers.
- Under profile `dev`/`test` only: a filter reading `X-Debug-User-Id` and `X-Debug-Roles` and building the security context.
- Enable method security (`@PreAuthorize`).
- Tests never build the debug headers themselves: they call one helper (`asCustomer(15)`, `asEmployee(7)`, `asAdmin(1)`). In task 3.10 only this helper changes to real JWTs, not hundreds of tests.
- **Refs:** §6.3, §18 (Phase 1)
- **Done when:** a MockMvc test shows an ADMIN-only endpoint returns 403 for a CUSTOMER and 401 with no user.

### [x] 1.7 Products API
- `GET /api/products` (public), `POST`, `PUT /{id}`, `PUT /{id}/deactivate` (ADMIN). Validation rules from the schema (per-transfer ≤ daily limit, code format).
- **Refs:** §8.3 (Products)
- **Done when:** MockMvc tests cover success, validation error, duplicate code (409), wrong role.

### [x] 1.8 Account number generator
- Take the next value from `account_number_seq`, build `bank(3) + branch(3) + sequence(16)`, add the mod-97 check key.
- Also a `isValid(accountNumber)` method.
- **Refs:** §8.2
- **Done when:** unit tests check length 24, valid key, and that changing one digit makes it invalid.

### [x] 1.9 User directory client (stub)
- Interface `UserDirectoryClient.getSummary(userId)` returning `id, displayName, status, kycStatus`.
- `dev`/`test` stub: always ACTIVE + VERIFIED, display name "User {id}." masked.
- **Refs:** §8.4 (Opening an account)
- **Done when:** the stub is injected under `dev` and `test` profiles.

### [x] 1.10 Open and read accounts
- `POST /api/accounts` (CUSTOMER), `POST /api/accounts/for-user/{userId}` (EMPLOYEE).
- Rules: KYC + ACTIVE via the client, product active, max per user, copy limits from product, masked display name snapshot, balance 0.
- `GET /api/accounts/my`, `GET /api/accounts/{id}` (owner or staff; **404 for others**).
- Write the `account.opened` outbox event when task 1.16 exists (come back and add it then, or do 1.16 first).
- **Refs:** §8.3, §8.4, §6.4
- **Done when:** tests cover opening, max-per-user (409), inactive product, other user's account → 404.

### [x] 1.11 Journal domain model
- Records `JournalEntryDraft` (type, source, sourceRef, currency, description, lines) and `PostingLine` (accountId, direction, amount).
- Validation: at least 2 lines, debits = credits, amounts > 0 with ≤ 2 decimals, one currency.
- JPA entities `JournalEntry`, `Posting`.
- **Refs:** §4
- **Done when:** unit tests cover every validation rule.

### [x] 1.12 PostingService
- The **only** class that changes balances. `@Transactional(isolation = READ_COMMITTED)`.
- Steps: validate draft → lock customer accounts first (ordered by id) → check status and overdraft for debits (the freeze check is added in 1.14) → insert entry + postings → update customer balances → `balance_after` on customer postings only.
- Unique `(source, source_ref)` violation → a clear `DUPLICATE` error.
- **Refs:** §4 (Implementation rule), §5.2, §8.4 (debit and credit rules)
- **Done when:** integration tests: a balanced draft updates balances; an unbalanced one changes nothing; overdraft limit respected; credit to CLOSED rejected; system account balance unchanged in its row.

### [x] 1.13 Audit service
- `AuditService.record(action, targetType, targetId, details)` writing to `audit_log` in the current transaction, using `CurrentUser`.
- Put it in **common-web** so auth-service reuses it in Phase 3.
- **Refs:** §5.7
- **Done when:** a test shows an audit row is rolled back together with a failing business transaction.

### [x] 1.14 Freezes
- Entity `AccountFreeze`; `isFrozen(accountId)` = any unreleased freeze.
- `POST /api/accounts/{id}/freezes` (EMPLOYEE, MANUAL), `POST /api/accounts/{id}/freezes/{freezeId}/release` (EMPLOYEE for MANUAL, ADMIN for any).
- PostingService rejects debits on frozen accounts, still allows credits.
- Audit every freeze and release. Write `account.frozen` / `account.unfrozen` outbox events (once 1.16 exists).
- **Refs:** §5.3, §8.3
- **Done when:** tests: two freezes, release one → still frozen; frozen account can receive but not send.

### [x] 1.15 Idempotency component
- `IdempotencyService`: hash the request (SHA-256 of a canonical JSON), `find(scope, key)`, `store(scope, key, hash, status, body)` in the current transaction.
- Same key + same hash → stored response; different hash → 409 `IDEMPOTENCY_KEY_REUSED`.
- Unique-key violation on store → caller re-reads and returns the stored response.
- **Refs:** §5.1
- **Done when:** unit + integration tests cover found / reused / race on insert.

### [x] 1.16 Outbox writer
- `OutboxService.add(EventEnvelope)` inserts a PENDING row in the current transaction. No publisher yet.
- **Refs:** §5.4, §18 (Phase 1)
- **Done when:** a test shows the outbox row is rolled back with its business transaction.

### [x] 1.17 Cash desk: deposits and withdrawals
- `POST /api/cash/deposits`, `POST /api/cash/withdrawals` (EMPLOYEE, `Idempotency-Key` required).
- Amounts < 50,000: create `CashOperation` COMPLETED + journal entry against `CASH_VAULT_MAD` + outbox `cash.completed` + idempotency record, one transaction.
- Business failure (insufficient funds, frozen) → FAILED operation saved, 422.
- **Refs:** §4 (postings table), §8.3 (Cash desk), §8.4
- **Done when:** tests: deposit increases balance, withdrawal respects overdraft, same key twice → one operation.

### [x] 1.18 Cash desk: four-eyes approval
- Amounts ≥ 50,000 → `PENDING_APPROVAL`, no money moves.
- `GET /api/cash/operations?status=PENDING_APPROVAL`, `POST /{id}/approve`, `POST /{id}/reject` — never by the requester.
- **Refs:** §8.4 (Cash desk)
- **Done when:** tests: requester can't approve own operation (403); approval posts the entry; rejection doesn't.

### [x] 1.19 Fraud client (stub)
- Interface `FraudClient.check(request)` → `decision, score, triggeredRules`; can throw `FraudUnavailableException`.
- `dev`/`test` stub: always ALLOW. A test-only configurable stub lets tests force REVIEW, BLOCK or unavailable.
- **Refs:** §8.5 (step 5)
- **Done when:** both stubs exist and are selectable in tests.

### [x] 1.20 Transfers part 1: validation and read-only checks
- Request record + bean validation. `Idempotency-Key` 8–64 chars.
- Read-only transaction: source owned and ACTIVE, destination found by number and ACTIVE, not the same account, same currency, ≤ per-transfer limit.
- **Refs:** §8.5 (steps 1–4)
- **Done when:** tests for each failure code (`SAME_ACCOUNT`, `CURRENCY_MISMATCH`, `PER_TRANSFER_LIMIT_EXCEEDED`, 404 destination).

### [x] 1.21 Transfers part 2: the money transaction
- READ COMMITTED transaction, **lock first**, re-check status/freezes, daily limit (COMPLETED + ON_HOLD today, excluding itself, Casablanca "today"), post, save COMPLETED + outbox `transfer.completed` + idempotency → 201.
- Business failure → rollback, then a new transaction saves FAILED + `transfer.failed` + idempotency → 422.
- **Refs:** §5.1, §5.2, §8.5 (steps 6–7)
- **Done when:** tests: success, insufficient funds, daily limit, frozen source, retry with same key returns the same response.

### [x] 1.22 Transfers part 3: fraud outcomes and reading
- Use the fraud client: ALLOW → 1.21; REVIEW → ON_HOLD (202); BLOCK → REJECTED (422); unavailable → < 2,000 UNCHECKED and continue, ≥ 2,000 ON_HOLD `FRAUD_UNAVAILABLE`. Each save writes outbox + idempotency.
- `GET /api/transfers/{id}`, `GET /api/transfers/my`, `POST /api/transfers/{id}/cancel` (only ON_HOLD), `POST /api/transfers/search` (staff).
- **Refs:** §8.3 (Transfers), §8.5
- **Done when:** tests for each fraud outcome and for cancel.

### [x] 1.23 Account lookup
- `GET /api/accounts/lookup?number=` → `accountNumber, ownerDisplayName, currency`, ACTIVE accounts only, never the balance. (Rate limit comes in 3.13.)
- **Refs:** §8.3, §6.4
- **Done when:** tests: active account found, closed account → 404, invalid number → 400.

### [x] 1.24 Statements and CSV export
- `GET /api/accounts/{id}/statement?from&to&page&size` → postings with `balanceAfter`, entry type, description, reference.
- `GET /api/accounts/{id}/statement/export` → CSV.
- **Refs:** §8.3
- **Done when:** tests: paging and date filter work; CSV has a header and one line per posting.

### [x] 1.25 Limits and closing
- `PUT /api/accounts/{id}/limits` (ADMIN, audited).
- `POST /api/accounts/{id}/close`: balance 0, no ON_HOLD transfers, no PENDING_APPROVAL cash; outbox `account.closed`.
- **Refs:** §8.3, §8.4 (Closing, Changing limits)
- **Done when:** tests for each refusal reason and a successful close.

### [x] 1.26 Reversals
- `POST /api/journal-entries/{id}/reverse` (ADMIN, reason 5–500 chars), `GET /api/journal-entries/{id}`.
- Mirror postings, `reverses_entry_id`, bypass freeze/overdraft, add `NEGATIVE_BALANCE` freeze when needed, refuse CLOSED accounts and REVERSAL entries, audit.
- **Refs:** §8.4 (Reversals), §5.3
- **Done when:** tests: reversing a deposit, reversing twice (409), reversal causing NEGATIVE_BALANCE freeze.

### [x] 1.27 Account search and admin stats
- `POST /api/accounts/search` (EMPLOYEE, ADMIN): filters by number, owner id, status, product, frozen yes/no, balance range; paging and sorting.
- `GET /api/admin/stats` (ADMIN): accounts by product and status, transfers by status, volume per day.
- **Refs:** §8.3 (Accounts, Journal and admin)
- **Done when:** tests for each filter and for the role rules.

### [x] 1.28 Phase 1 wrap-up
- Check that every event in §8.8 is written by some task (the publisher comes in Phase 4).
- Swagger: every endpoint has a summary and example.
- A `docs/http/ledger.http` file (IntelliJ / VS Code REST Client) that walks through: open account → deposit → transfer → statement.
- **Refs:** §8.8, §18 (Phase 1)
- **Done when:** the walk-through runs by hand and every journal entry in the DB is balanced.

---

# Phase 2 — Prove It

### [x] 2.1 Test infrastructure
- Clean `ledger_test` between test classes (Flyway clean+migrate or a truncate helper that keeps seed data). Flyway clean is disabled by default: allow it **only** in the `test` profile (`spring.flyway.clean-disabled=false`).
- Test data builders (`aCustomerAccount().withBalance(500)`…) that create money through real deposits, not SQL updates.
- **Done when:** tests can run in any order and still pass.

### [x] 2.2 Domain unit tests
- Fill gaps: Money, journal validation, account numbers, interest formula (method only, job in 2.11).
- Optional: an ArchUnit test proving only `PostingService` changes account balances.
- **Done when:** domain package coverage ≥ 90%.

### [x] 2.3 Web-layer tests
- MockMvc: every endpoint's role rules, 404-for-others, validation error body shape.
- **Refs:** §6.3, §12
- **Done when:** each controller has role and validation tests.

### [x] 2.4 Concurrency test helper
- A small helper: run N tasks with an `ExecutorService`, start them together with a `CountDownLatch`, collect results and exceptions.
- **Refs:** §13
- **Done when:** a trivial test using it passes reliably 10 times in a row.

### [x] 2.5 Concurrency tests 1 and 2
- Test 1: no overspend (500 MAD, 100 × 10).
- Test 2: money conserved (20 accounts, 2,000 random transfers), no deadlock errors.
- **Refs:** §13
- **Done when:** both pass 10 runs in a row.

### [x] 2.6 Concurrency tests 3 and 4 + the experiment
- Test 3: idempotency race (20 × same key → 1 entry, 20 identical responses).
- Test 4: daily-limit race (exactly 10 COMPLETED).
- Experiment: temporarily switch to REPEATABLE READ with a read before the lock, watch test 4 fail, write down why in `docs/results/isolation-experiment.md`, then switch back.
- **Refs:** §5.2, §13
- **Done when:** tests pass and the experiment note exists.

### [x] 2.7 Concurrency test 5
- 50 parallel deposits into 50 accounts: none blocks on `CASH_VAULT_MAD`, computed vault balance is correct.
- **Refs:** §4 (System accounts), §13
- **Done when:** passes 10 runs in a row.

### [x] 2.8 Reconciliation
- `ReconciliationService` with the 3 checks, a `reconciliation_runs` row per run, `reconciliation.failed` outbox event on mismatch.
- `POST /api/admin/reconciliation/run`, `GET /api/admin/reconciliation/runs`.
- Add an "after each integration test → reconciliation is OK" hook.
- **Refs:** §8.7, §13 (test 6)
- **Done when:** a test that corrupts a balance on purpose (SQL) gets MISMATCH; all other tests stay OK.
- Added after the Phase 2 review: the daily run at 03:00 (§8.6), `ScheduledJobs.reconcileDaily` under ShedLock. No task had scheduled it.

### [x] 2.9 ShedLock and simple jobs
- ShedLock with the JDBC provider. Inject a `Clock` everywhere time is used (testable).
- Jobs: hold expiry (ON_HOLD → EXPIRED), cash approval expiry (24 h), cleanup (idempotency records, sent outbox rows).
- **Refs:** §5.6, §8.6
- **Done when:** tests with a fixed `Clock` prove each job and that running it twice changes nothing more.

### [x] 2.10 Daily balance snapshot
- Last posting before Casablanca midnight, or previous snapshot; backfill missing days.
- **Refs:** §8.6
- **Done when:** a test with postings just before and just after midnight stores the right value.

### [x] 2.11 Monthly fee and interest
- Fee job (waive if unaffordable, log it), interest job (average daily balance formula, HALF_EVEN), both idempotent through `source_ref`.
- **Refs:** §8.6, §4 (postings table)
- **Done when:** tests: fee charged once even if run twice; waived fee; interest calculated on a known example.

### [x] 2.12 Coverage gate
- JaCoCo rule: ≥ 80% line coverage on ledger domain and service packages; build fails below.
- **Refs:** §13
- **Done when:** `mvn verify` enforces the rule and passes.

---

# Phase 3 — Security

### [x] 3.1 auth-service skeleton
- New module, `auth_db` + `auth_test` + `auth_user` (script `docs/sql/02-create-auth-database.sql`), migrations for `users` (including `must_change_password`), `refresh_tokens`, `password_reset_tokens`, `audit_log`, `outbox_events`, `shedlock`.
- Reuse common-web: error handling, correlation id, `AuditService`, outbox writer.
- **Refs:** §7
- **Done when:** app starts on 8081, `mvn verify` passes.

### [x] 3.2 Keys, JWT and JWKS
- Generate an RSA key pair (document the command in the README; key files never committed).
- `JwtService` issues RS256 access tokens (10 min, claims from §6.1) with a `kid`.
- `GET /.well-known/jwks.json`.
- **Refs:** §6.1
- **Done when:** a test decodes an issued token with the public key from the JWKS endpoint.

### [x] 3.3 Signup
- `POST /auth/signup` with all validation rules; national ID AES-GCM + HMAC; BCrypt 12; role CUSTOMER, KYC PENDING; outbox `user.registered`.
- **Refs:** §7 (Validation), §6.4
- **Done when:** tests: success, each validation rule, duplicate email/phone/national ID → 409.

### [x] 3.4 Login and lockout
- `POST /auth/login`: 5 failures → locked 15 min, success resets the counter, `last_login_at`.
- Returns the access token and sets the refresh cookie (`httpOnly; Secure; SameSite=Strict; Path=/auth`).
- Signup (3.3) returns only the access token: make it set the refresh cookie too, like login (§7).
- If `must_change_password` is true: the response says so, and the token carries the `pwdChange` claim (see §6.1). With that claim, the shared converter gives **no roles**, so only `change-password` works until the password is changed.
- **Refs:** §6.1, §6.4
- **Done when:** tests: success, wrong password, lockout and unlock after time (fixed `Clock`).

### [x] 3.5 Refresh rotation and logout
- `POST /auth/refresh` from the cookie: rotate inside the same family; reuse of a revoked token revokes the family.
- `POST /auth/logout` revokes the family.
- **Refs:** §6.1
- **Done when:** tests: normal rotation, reuse detection, logout.

### [x] 3.6 Resource server and profile
- Shared JWT → authorities converter (roles claim) in common-web.
- auth-service validates its own tokens for `/api/**`.
- `GET/PUT /api/users/me` (name and date of birth read-only after KYC VERIFIED; outbox `user.updated`).
- **Refs:** §7
- **Done when:** tests with real signed tokens.

### [x] 3.7 Staff endpoints and admin seed
- `GET /api/users/{id}`, `POST /api/users/search`, `PUT /api/users/{id}/kyc`, `/role`, `/lock`, `/unlock`, `POST /api/staff`; all audited; outbox events.
- `ApplicationRunner` that creates the first ADMIN from an env variable if none exists.
- Staff and the seeded admin are created with `must_change_password = true`; `change-password` sets it to false.
- **Refs:** §7, §17 (Seed data)
- **Done when:** tests for each endpoint's rules (no self role change, no self lock, note required on KYC reject), and a new staff member can do nothing except change their password.

### [x] 3.8 Passwords
- `forgot-password` (same answer always; email sent directly via SMTP/Mailtrap), `reset-password` (single use, revokes all sessions), `change-password` (revokes other sessions; outbox `user.password-changed`).
- **Refs:** §6.4, §7
- `change-password` sets `must_change_password = false` (staff and the seeded admin, task 3.7).
- **Done when:** tests with a fake mail sender cover all three. A new staff member (3.7) can use the API after changing the temporary password.

### [x] 3.9 Internal summary endpoint and service keys
- Service-key filter in common-web (`X-Service-Name` + `X-Service-Key`, allowed callers per endpoint from config).
- `GET /internal/users/{id}/summary`.
- **Refs:** §6.2, §7
- **Done when:** tests: right key → 200, wrong caller or key → 401.

### [x] 3.10 Ledger uses real JWTs
- Remove the dev auth filter; ledger becomes an OAuth2 resource server with `jwk-set-uri`.
- Test helper that creates signed test tokens (test key pair) so ledger tests don't need auth-service running.
- **Refs:** §6.1, §18 (Phase 3)
- **Done when:** all ledger tests pass with real tokens.

### [x] 3.11 Ledger: real user directory client
- `@HttpExchange` client on `RestClient` + Resilience4j timeout and circuit breaker + service key header + forwarded `X-Correlation-Id`. The stub stays for the `dev` profile only if you want.
- auth down → 503 when opening an account (fail closed).
- **Refs:** §2, §3 (Core rules), §8.4
- **Done when:** WireMock tests: success, timeout, circuit open.

### [x] 3.12 API gateway
- New module (WebFlux gateway starter), routes from §6/§8–10, validates JWTs, denies `/internal/**`, CORS for `http://localhost:5173` with credentials, forwards the correlation id.
- **Refs:** §3, §6.2
- **Done when:** calls through 8080 reach both services; `/internal/...` through the gateway → 403/404.

### [x] 3.13 Gateway rate limiting
- Custom `GlobalFilter` with Bucket4j: login 20/min per IP, account lookup 20/min per user; 429 with the standard error body.
- **Refs:** §6.4
- **Done when:** a test (or `.http` script) shows the 21st call gets 429.

### [x] 3.14 End-to-end walk-through
- `docs/http/e2e.http`: signup → admin verifies KYC → open account → deposit (employee) → transfer → statement, all through the gateway.
- **Done when:** the walk-through runs by hand without errors.
- Note (2026-12-08): run by a script against the three real services on the test databases, not by hand. The same steps are in `docs/http/e2e.postman_collection.json`.

---

# Phase 4 — Events

### [x] 4.1 RabbitMQ setup and topology
- Install RabbitMQ (+ Erlang), enable the management plugin.
- Declare `banking.events` (topic), `banking.dlx`, and each consumer's queue + `.dlq` (each service declares its own queues).
- **Refs:** §11
- **Done when:** the management UI shows the exchange and queues after starting the services.

### [x] 4.2 Outbox publisher
- Scheduled every second, `FOR UPDATE SKIP LOCKED`, batch 100, publisher confirms, mark SENT after confirm, backoff, FAILED after 10 attempts, `outbox_pending` gauge.
- Put it in common-web so every producer reuses it.
- **Refs:** §5.4
- **Done when:** a test publishes PENDING rows and they become SENT.

### [x] 4.3 Ledger publishes its events
- Turn on the publisher in ledger; check every event from §8.8 is written with the right routing key and payload.
- **Refs:** §8.8, §11
- **Done when:** messages appear in a temporary test queue for each event type.

### [x] 4.4 Auth publishes its events
- Publisher on in auth-service; check every `user.*` event.
- `outbox_events.payload` as text, like `V8` in ledger-service (§5.4).
- **Refs:** §7 (Events produced), §11
- **Done when:** same check as 4.3.

### [x] 4.5 notification-service skeleton
- Module, `notification_db` + test schema + user, migrations for all tables in §10.
- Add the `/api/notifications/**` route to the gateway (SSE must not be buffered or timed out by the gateway).
- **Refs:** §10
- **Done when:** app starts on 8084, `mvn verify` passes.

### [x] 4.6 Idempotent consumer base
- A base/helper in **common-web** (ledger and fraud reuse it in Phase 5): check `processed_events`, run the handler, insert the processed row, all in one transaction. Retry 3 times then DLQ.
- **Refs:** §5.5
- **Done when:** a test delivers the same event twice and the effect happens once; a failing handler ends in the DLQ.

### [x] 4.7 User directory
- Consume `user.*` events into `user_directory`, ignoring older `aggregateVersion`.
- **Refs:** §10, §5.5
- **Done when:** a test sends v2 then v1 and v2 stays.

### [x] 4.8 Notifications from events
- Map each event type to a notification (title, message, link) using Thymeleaf templates in FR and EN.
- **Refs:** §10, §11
- **Done when:** a test per event type creates the right notification in the right language.

### [x] 4.9 Preferences
- `GET/PUT /api/notifications/preferences`; security types can't have both channels off.
- **Refs:** §10
- **Done when:** tests for the security rule.

### [x] 4.10 In-app API
- `my`, `unread-count`, `{id}/read`, `read-all`; owner only.
- **Refs:** §10
- **Done when:** tests including another user's notification → 404.

### [x] 4.11 Email delivery
- `email_deliveries` + job: send via SMTP (Mailtrap), 3 retries with backoff, then FAILED.
- **Refs:** §10
- **Done when:** a test with a failing fake sender ends FAILED after 3 tries; a real email arrives in Mailtrap.

### [x] 4.12 Real-time stream
- `POST /api/notifications/stream-ticket` (one-time, 30 s) and `GET /api/notifications/stream?ticket=` (SSE). Push the new unread count.
- Let `GET /api/notifications/stream` through without a token, in the gateway and in notification-service: the ticket replaces it.
- **Refs:** §10
- **Done when:** `curl` on the stream shows an update when a transfer completes.

### [x] 4.13 Staff notifications, broadcast, cleanup
- Staff notifications from §10, `POST /api/notifications/broadcast` (ADMIN), 90-day cleanup job.
- **Refs:** §10
- **Done when:** tests for broadcast to a role and for cleanup.

### [x] 4.14 Resilience check
- Stop RabbitMQ, make 20 transfers, start it again.
- **Done when:** all 20 notifications arrive, none twice, and outbox rows are all SENT. Write what you saw in `docs/results/rabbitmq-outage.md`.

### [x] 4.15 Tests on every push (GitHub Actions)
- A workflow in `.github/workflows` that runs the full `mvn verify` on GitHub's machine for every push and pull request: JDK 17, MySQL 8.4, RabbitMQ with the `bank_test` virtual host, Maven cache.
- Create the schemas and users with the scripts in `docs/sql`. Passwords are made up for each run, never committed.
- If it fails, keep the test reports so they can be downloaded. Status badge in the README.
- **Refs:** §13, §17 (add a short CI part to §13 first)
- **Done when:** a push shows a green run on GitHub, and a test broken on purpose on a branch shows a red one.

---

# Phase 5 — Fraud

### [x] 5.1 fraud-service skeleton
- Module, `fraud_db` + test schema + user, migrations (§9 tables), seed the 5 rules.
- Add the `/api/fraud/**` route to the gateway. Turn on the outbox publisher and declare fraud's queues.
- **Refs:** §9
- **Done when:** app starts on 8083, rules are in the DB.

### [x] 5.2 Rule engine
- A sealed interface `FraudRule` with one implementation per rule type; parameters parsed from JSON; rules cached 60 s and evicted on change.
- **Refs:** §9 (Rules)
- **Done when:** unit tests per rule with fixed `Clock` (night rule in Casablanca time).

### [x] 5.3 Pre-check endpoint
- `POST /internal/fraud/check` (service key): save `check_request`, score, decision, create alert for REVIEW/BLOCK, outbox `fraud.alert.raised` for CRITICAL.
- **Refs:** §9
- **Done when:** tests for ALLOW, REVIEW (score 70 example), BLOCK; response time well under 300 ms locally.

### [x] 5.4 Transfer outcomes consumer
- Consume `transfer.completed/failed/rejected` into `transfer_outcomes` (idempotent).
- **Refs:** §9, §11
- **Done when:** NEW_DESTINATION and REPEATED_FAILURES rules use this data in a test.

### [x] 5.5 Alerts API
- List, get, my, assign (`fraud.alert.assigned`, §11: notification-service already tells the assignee, task 4.13), resolve (`fraud.alert.resolved`), customer response (DENIED → CRITICAL + `fraud.alert.raised`).
- **Refs:** §9 (Endpoints, Rules of the workflow)
- **Done when:** tests for each endpoint and for "answer only once".

### [x] 5.6 Rules API and stats
- Admin CRUD + enable/disable; evict the cache.
- `GET /api/fraud/stats` (ADMIN): alerts by severity and status, false-positive rate, top triggered rules.
- **Refs:** §9
- **Done when:** a test changes a weight and the next check uses it.

### [x] 5.7 Ledger: real fraud client
- `@HttpExchange` client, 800 ms timeout, circuit breaker, **no retry**, service key; fail policy from §8.5.
- **Refs:** §8.5 (step 5)
- **Done when:** WireMock tests: ALLOW, REVIEW, BLOCK, slow (> 800 ms) small amount → UNCHECKED, slow big amount → ON_HOLD.

### [x] 5.8 Ledger: fraud event consumers
- `fraud.alert.raised` CRITICAL → FRAUD freeze (idempotent by alert id).
- `fraud.alert.resolved` → FALSE_POSITIVE → release that freeze and execute the held transfer; CONFIRMED_FRAUD → REJECTED, the freeze stays (§5.3).
- **Refs:** §8.5 (Held transfers), §8.9
- **Done when:** tests for each path, including the held transfer failing for insufficient funds.

### [x] 5.9 Ledger: fraud recheck job
- Every minute, re-check `FRAUD_UNAVAILABLE` holds.
- **Refs:** §8.6
- **Done when:** a test: fraud down → hold; fraud back → transfer completed by the job.

### [x] 5.10 Asynchronous review
- In fraud-service, on `transfer.completed` with `UNCHECKED`, run the rules and raise an alert if needed.
- **Refs:** §9 (Rules of the workflow)
- **Done when:** a test raises an alert for a risky UNCHECKED transfer.

### [x] 5.11 Fraud end-to-end
- `docs/http/fraud.http`: a big transfer to a new destination → ON_HOLD → employee resolves FALSE_POSITIVE → COMPLETED; a blocked one → account frozen → resolved → unfrozen.
- **Done when:** both scenarios run by hand through the gateway.

---

# Phase 6 — Measure

### [x] 6.1 Metrics
- Custom Micrometer metrics from §14; expose `/actuator/prometheus` or read them via `/actuator/metrics`.
- **Refs:** §14
- **Done when:** every metric shows a value after a few transfers.

### [x] 6.2 Tracing
- Micrometer Tracing → Zipkin; traces cross gateway → ledger → fraud and through RabbitMQ.
- **Refs:** §2
- **Done when:** one transfer shows a single trace across services in the Zipkin UI.

### [x] 6.3 Demo data
- Profile `demo` in auth and ledger: 1,000 verified customers with accounts and starting deposits, and a CSV of them for k6 (k6 logs in itself: tokens last 10 minutes, see §17).
- **Refs:** §17 (Demo data)
- **Done when:** reconciliation is OK after seeding.

### [x] 6.4 k6 scripts
- `load-tests/`: the 4 scenarios from §14.
- **Refs:** §14
- **Done when:** each script runs for 1 minute without script errors.

### [x] 6.5 Baseline
- Run all scenarios, fill the results table in `docs/results/`, run reconciliation after each.
- **Done when:** baseline numbers are written down.

### [x] 6.6 Experiment 3
- Index experiment: replace `idx_account_time (account_id, created_at)` with an index on `account_id` alone (the foreign key `fk_post_account` needs one), run `statements-read.js`, put the composite index back, run it again.
- Experiment 2 (pool size 10 → 20 → 40) is not run: on one laptop where every service shares the CPU, a bigger pool mostly moves the queue from the pool to the CPU, and each try repeats the long transfer runs. One line in the results says so. (Decided 2026-12-11 after the baseline.)
- **Done when:** results and a short conclusion are written.

### Experiment 4: optimistic locking (6.7.1–6.7.5)
Split on 2026-12-11 into small tasks. Instead of a branch, optimistic locking comes **behind a setting** (`banking.transfer.locking: pessimistic | optimistic`, default `pessimistic`): both ways stay in the code and are tested, so each small task can pass `mvn verify` on `main`, and the measurement switches with one environment variable. `LedgerAccount` already has a `@Version` column (no migration).

### [x] 6.7.1 Design
- Write the optimistic way into DESIGN (§8.5 transfer flow and §14): which reads lose `FOR UPDATE` (transfer and `PostingService`), what still protects the balance (the `@Version` check on update), how the daily limit and overdraft stay safe without the lock, where the retry sits (outside the transaction: a retry is a new transaction), how many tries, the pause between them, and the error when all tries lose.
- **Done when:** the DESIGN text answers those questions; no code yet.

### [x] 6.7.2 The setting and the optimistic reads
- `banking.transfer.locking` property; in `optimistic` mode the transfer and `PostingService` read the accounts without `FOR UPDATE`, and a collision ends in Spring's `OptimisticLockingFailureException`. Lock wait metric (`lock.wait`) still recorded, tagged with the mode.
- From the 6.7.1 design (§8.5 "Optimistic mode"): only step 6 of a new transfer changes; `PostingService` gets an entry point for accounts already loaded (no lock, no refresh) that updates the accounts, ascending id, **before** inserting the postings; freeze changes force a version increment (`PESSIMISTIC_FORCE_INCREMENT`, both modes).
- Tests: a normal transfer works in both modes; two transfers forced to collide in `optimistic` mode: one wins, the other fails with the exception, balances right. A freeze placed after an optimistic transfer read its accounts makes that transfer collide.
- **Done when:** both tests pass and `mvn verify` passes.

### [x] 6.7.3 Retry
- When a transfer loses a collision, run its transaction again (new transaction, same idempotency key), up to the tries and pause chosen in 6.7.1 (5 tries, random pause up to 10 ms × 2^(n−2), settings `banking.transfer.optimistic.max-attempts` and `.backoff`); retried on `ConcurrencyFailureException` (collision or deadlock). When all tries lose: `409 ACCOUNT_BUSY` (new error code), not stored as the idempotency answer, no money moved. Counter `transfer.collisions{result=retried|gave_up}`.
- Tests: a collision then success; all tries lose → the error, nothing posted, the idempotency key can be used again.
- **Done when:** tests pass and `mvn verify` passes.

### [x] 6.7.4 Proof under parallel load
- Run the parallel tests (`TransferConcurrencyTest`, `CashVaultConcurrencyTest`: many operations at once on the same accounts) in `optimistic` mode too: no lost update, overdraft never passed, daily limit holds, reconciliation OK.
- **Done when:** they pass in both modes and `mvn verify` passes.

### [x] 6.7.5 Measure and decide
- Ledger with `optimistic`: run `transfers-hot-account.js` and `transfers-random.js` as in the baseline (`load-tests/README.md`); write `docs/results/optimistic-locking.md` next to the baseline numbers (throughput, p50/p95/p99, retries, give-ups).
- Fill row 4 of `docs/results/SUMMARY.md`.
- **Done when:** results written and the default chosen (DESIGN updated if it changes).

### [—] 6.8 Experiment 5 (dropped)
- ~~Java 21 + virtual threads on a branch (check 0.3's versions support it); compare.~~
- Dropped 2026-12-11: it needs a JDK 21 install and a project upgrade for numbers that would be noisy on one 15 W laptop. Belongs with a real Java 21 upgrade later, not in Phase 6.

### [x] 6.9 Experiment 6 and summary
- Outbox batch size, as the setting `banking.outbox.batch-size`. Before measuring it (2026-12-12): the batch query read the whole table (357,098 rows, 4 s per batch, see DESIGN §5.4), so the index becomes `(status, id)` in ledger, auth and fraud, with a test that the batch query uses it. Measure: old index vs new index, then batch 100 vs 500.
- Then a one-page summary of all experiments.
- **Done when:** `docs/results/SUMMARY.md` exists.


### [x] 6.10 Login: BCrypt outside the transaction
- Found by the baseline (`docs/results/baseline.md`, finding 2): a login holds a database connection during BCrypt, so auth-service does 8–17 logins/s. Split the login into read, BCrypt with no transaction, then a short locked transaction that re-checks (DESIGN §6.4).
- Tests: BCrypt runs with no transaction open; a password changed during the check → 401, not counted; the existing login tests (parallel guesses: exactly 5 counted) still pass.
- Measure logins per second before and after. (Measured: 28.1 → 30.8/s; the CPU, not the pool, is the limit; see baseline.md finding 2.)
- **Done when:** tests pass, the measurement is in `docs/results/baseline.md` next to finding 2, and `mvn verify` passes.

### [x] 6.11 Reconciliation answers at once
- Found by the baseline (finding 4): the reconciliation takes 21 s and more as the ledger grows, past the gateway's 10 s timeout. `POST /api/admin/reconciliation/run` starts the run in the background and answers **202** with the RUNNING run; `GET /api/admin/reconciliation/runs/{id}` gives its result. One run at a time: a second POST while one runs gets that run. The daily job still runs it directly (DESIGN §8.7).
- Tests: 202 then the result by id; a second POST during a run gets the same run; an error still ends as ERROR.
- **Done when:** the run works through the gateway and `mvn verify` passes.

### [x] 6.12 One-click start and stop
- `scripts/start-bank.ps1`: starts MySQL, RabbitMQ and Zipkin if they are not running (and waits until each answers), rebuilds the jars only when the code is newer, then starts the 5 services in parallel from copies of the jars in `.run/` (git-ignored) and waits until each one has started. Passwords come from the User environment variables, never from a file. Says how long it took and where the logs are.
- `scripts/stop-bank.ps1`: stops exactly what the start script started (PIDs in `.run/pids.txt`); MySQL and RabbitMQ are shut down cleanly, and only if the start script started them.
- Desktop shortcuts "Start Bank" and "Stop Bank".
- **Refs:** §17
- **Done when:** from nothing running, one double-click gives a working bank (admin login through the gateway) in under a minute, and "Stop Bank" leaves none of its processes behind. No Java changes, so the check is the real start and stop, not `mvn verify`.
- Measured (2026-12-12, laptop on battery, jars up to date): **57 s** from the desktop shortcut (another battery run: 89 s; on battery the CPU speed varies). Starting the services while RabbitMQ boots took it from 75 s to 57 s. Admin login through the gateway works; after the late RabbitMQ, all 3 queues got their consumer. Stop leaves no process and no open port. Not measured plugged in.

---

# Phase 7 — Frontend

React + TypeScript in `frontend/`, talking only to the gateway (§15). Each task is **one screen or one piece of plumbing**, with its own tests (Vitest + React Testing Library, the API mocked with MSW). A task is done when its "Done when" line is true and `npm run check` passes in `frontend/` (lint, typecheck, tests, build); `mvn verify` too if a backend file changed.

## Foundation

### [x] 7.1 Project skeleton
- Vite + React + TypeScript in `frontend/`, oxlint (not ESLint: see §15), Vitest + React Testing Library + MSW.
- `npm run check` = lint + typecheck + tests + build.
- **Refs:** §15
- **Done when:** a test renders the app and `npm run check` passes.

### [x] 7.2 Theme and app shell
- MUI theme, top bar, side menu, React Router, a 404 page.
- **Done when:** a test shows each route rendered inside the shell.

### [x] 7.3 API base and first call
- Redux Toolkit store, RTK Query base query, Vite dev proxy to the gateway (8080), a public Products page.
- **Refs:** §15
- **Done when:** the page lists `/api/products` through the gateway.

### [x] 7.4 Error handling
- Read the error body (§12): field errors go onto the form's fields; other errors show in a snackbar; one place handles 403, 404 and 5xx.
- **Refs:** §12
- **Done when:** tests for a 400 with field errors, a 409 and a 503.

### [x] 7.5 Money and dates
- Money with `Intl.NumberFormat` and the account currency; dates in Casablanca time.
- **Refs:** §3 Core rules (rule 7, time), §15
- **Done when:** unit tests: negative amounts, 0.10, thousands separators, a date around midnight.

## Auth

### [x] 7.6 Login page
- Login form; the access token lives in memory only, the user in a Redux slice; a clear message for a wrong password; `mustChangePassword` sends to the change-password page.
- **Refs:** §6.1, §15
- **Done when:** after login the user's name shows, and a test proves the token is never in `localStorage`.

### [x] 7.7 Refresh and logout
- On a 401, one shared `/auth/refresh` (requests that fail at the same time wait for it), then retry once; if the refresh fails, log out. Refresh once at startup. Logout button.
- **Refs:** §15
- **Done when:** a page reload keeps you logged in (through the refresh cookie), and an MSW test shows two parallel 401s make one refresh call.

### [x] 7.8 Roles and change password
- Protected routes by role (CUSTOMER, EMPLOYEE, ADMIN); change-password page.
- **Refs:** §6.3
- **Done when:** a customer opening a back-office URL gets the 403 page, and an employee on first login must change the password before anything else.

### [x] 7.9 Signup
- Signup form; the zod rules mirror the backend's; a "KYC pending" page after signing up.
- **Done when:** a field error from the server shows on the right field.

### [x] 7.10 Forgot and reset password
- Forgot-password form and the reset page from the email link.
- **Done when:** a reset works with the link from the email (checked with Mailpit, since replaced by GreenMail; Mailtrap's free allowance ran out, see DESIGN §17).

## Customer

### [x] 7.11 Dashboard
- My accounts and balances; open a new account.
- **Done when:** a new verified customer opens an account and sees 0.00.

### [x] 7.12 Statement
- Statement per account, with paging and a date filter.
- **Done when:** the paging matches the API's `totalPages`.

### [x] 7.13 Statement CSV
- Download the statement from `/statement/export`.
- **Done when:** the file opens and its amounts are exact.

### [x] 7.14 Transfer form
- Destination lookup (masked name), zod validation, the account's limits shown.
- **Done when:** an unknown account number shows the lookup's "not found" message.

### [x] 7.15 Send and result
- Idempotency key rules from §15: a new key when the user presses Send; the same key only for an automatic retry after a network error or 5xx; a new key after any final answer.
- A result page for each answer: 201 COMPLETED, 202 ON_HOLD, 422 (rejected, limits, funds).
- **Refs:** §15, §8.5
- **Done when:** double-clicking Send creates one transfer.

### [x] 7.16 Transfer list and details
- `/transfers/my`, a transfer's details, cancel a held transfer.
- **Done when:** cancelling a hold shows it CANCELLED with code CANCELLED (the transfer's status; only the event other services receive is `transfer.failed` with code CANCELLED, §8.8).

### [ ] 7.17 Alerts "Was this you?"
- `/fraud/alerts/my`; the customer answers once.
- **Refs:** §9
- **Done when:** a second answer is refused with the 409 message.

### [ ] 7.18 Profile
- `/users/me`: personal data and KYC status.
- **Done when:** the profile shows the customer's data and KYC status.

## Notifications

### [ ] 7.19 Notifications page
- List, mark one read, mark all read, preferences.
- **Refs:** §10
- **Done when:** marking one read lowers the unread count.

### [ ] 7.20 Live badge
- Stream ticket + SSE, reconnect after a drop.
- **Refs:** §10
- **Done when:** the badge updates without reload after a transfer.

## Back office

### [ ] 7.21 Staff shell
- Back-office menu by role (EMPLOYEE, ADMIN).
- **Done when:** an employee doesn't see the admin entries.

### [ ] 7.22 KYC queue
- Users with KYC PENDING; verify or reject.
- **Done when:** an employee verifies a new customer.

### [ ] 7.23 Customer search and details
- Search users, a user's details and accounts, open an account for them.
- **Done when:** an employee finds a customer by email and opens an account for them.

### [ ] 7.24 Cash desk
- Deposit and withdrawal form, with an idempotency key.
- **Refs:** §8.4 (Cash desk)
- **Done when:** a 1,000 deposit shows on the customer's statement.

### [ ] 7.25 Approvals
- Pending cash operations; approve or reject (four-eyes).
- **Done when:** a 60,000 deposit needs a second employee.

### [ ] 7.26 Fraud alerts and held transfers
- Alerts list with filters, details (score, rules), assign (admin), resolve; held transfers.
- **Refs:** §9
- **Done when:** resolving FALSE_POSITIVE completes the held transfer (scenario 1 of `fraud.http`, in the browser).

### [ ] 7.27 Freezes
- Active freezes on an account; add and release.
- **Refs:** §5.3
- **Done when:** a FRAUD freeze shows, and is gone after its alert is resolved (scenario 2 of `fraud.http`).

### [ ] 7.28 Admin: accounts and staff
- Account limits, close an account, create staff, lock and unlock users.
- **Done when:** an admin creates an employee and sees the temporary password once.

### [ ] 7.29 Admin: products, rules and reconciliation
- Products, fraud rules and stats, reconciliation runs.
- **Done when:** a reconciliation run started in the browser shows OK.

### [ ] 7.30 Full demo in the browser
- The §18 Phase 7 demo written as a checklist in `docs/`.
- **Done when:** signup → KYC → deposit → transfer → fraud hold → resolve works in the browser.

---

# Phase 8 — Polish

### [ ] 8.1 README
- What it is, architecture diagram, how to run (from §17), main features, the concurrency and load-test results.
- **Done when:** README alone is enough to understand the project.

### [ ] 8.2 ADRs
- One short file per decision from §19 in `docs/adr/`.
- **Done when:** 14 ADR files exist.

### [ ] 8.3 API documentation
- Swagger descriptions, examples and error responses on every endpoint of every service.
- **Done when:** each Swagger UI is readable without the code.

### [ ] 8.4 Fresh-machine test
- Clone into a new folder and follow only the README.
- **Done when:** everything starts and the e2e `.http` files pass; fix the README where it was unclear.

### [ ] 8.5 Demo
- Script and record a 5-minute demo video (signup → KYC → deposit → transfer → fraud hold → resolve → reconciliation → load-test numbers).
- **Done when:** the video exists and is linked in the README.
