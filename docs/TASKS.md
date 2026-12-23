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
| 7. Frontend | 7.1 – 7.30 | ☑ |
| 7B. Dashboards and design | 7B.0 – 7B.16 | ☐ |
| 8. Polish | 8.1 – 8.5 | ☐ |
| 9. Data foundation | 9.1 – 9.17 | ☐ |
| 10. Big data and ML | 10.1 – 10.19 | ☐ |
| 11. Deep learning, graphs, cloud | 11.1 – 11.21 | ☐ |
| 12. The PFE | 12.1 – 12.13 | ☐ |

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

### [x] 7.17 Alerts "Was this you?"
- `/fraud/alerts/my`; the customer answers once.
- **Refs:** §9
- **Done when:** a second answer is refused with the 409 message.

### [x] 7.18 Profile
- `/users/me`: personal data and KYC status.
- **Done when:** the profile shows the customer's data and KYC status.

## Notifications

### [x] 7.19 Notifications page
- List, mark one read, mark all read, preferences.
- **Refs:** §10
- **Done when:** marking one read lowers the unread count.

### [x] 7.20 Live badge
- Stream ticket + SSE, reconnect after a drop.
- **Refs:** §10
- **Done when:** the badge updates without reload after a transfer.

## Back office

### [x] 7.21 Staff shell
- Back-office menu by role (EMPLOYEE, ADMIN).
- **Done when:** an employee doesn't see the admin entries.

### [x] 7.22 KYC queue
- Users with KYC PENDING; verify or reject.
- **Done when:** an employee verifies a new customer.

### [x] 7.23 Customer search and details
- Search users, a user's details and accounts, open an account for them.
- **Done when:** an employee finds a customer by email and opens an account for them.

### [x] 7.24 Cash desk
- Deposit and withdrawal form, with an idempotency key.
- **Refs:** §8.4 (Cash desk)
- **Done when:** a 1,000 deposit shows on the customer's statement.

### [x] 7.25 Approvals
- Pending cash operations; approve or reject (four-eyes).
- **Done when:** a 60,000 deposit needs a second employee.

### [x] 7.26 Fraud alerts and held transfers
- Alerts list with filters, details (score, rules), assign (admin), resolve; held transfers.
- **Refs:** §9
- **Done when:** resolving FALSE_POSITIVE completes the held transfer (scenario 1 of `fraud.http`, in the browser).

### [x] 7.27 Freezes
- Active freezes on an account; add and release.
- **Refs:** §5.3
- **Done when:** a FRAUD freeze shows, and is gone after its alert is resolved (scenario 2 of `fraud.http`).

### [x] 7.28 Admin: accounts and staff
- Account limits, close an account, create staff, lock and unlock users.
- **Done when:** an admin creates an employee and sees the temporary password once.

### [x] 7.29 Admin: products, rules and reconciliation
- Products, fraud rules and stats, reconciliation runs.
- **Done when:** a reconciliation run started in the browser shows OK.

### [x] 7.30 Full demo in the browser
- The §18 Phase 7 demo written as a checklist in `docs/`.
- **Done when:** signup → KYC → deposit → transfer → fraud hold → resolve works in the browser.

---

# Phase 7B — Dashboards and design

Phase 7 made every feature work; this phase makes the app pleasant to use and to show (§15 "Second round"). Same rules as Phase 7: one screen or one piece of plumbing per task, tests with every task, `npm run check` in `frontend/`. Tasks that change a backend file or a script (7B.0, 7B.6, 7B.7, 7B.12, 7B.13, 7B.15) also need `mvn verify`. Every page task is checked live in the browser too.

## Foundation

### [x] 7B.0 The whole app in one click
- `start-bank.ps1` ("Start Bank") also starts the frontend (Vite on 5173, hidden, its pid remembered; `npm install` first only when `node_modules` is missing or older than `package-lock.json`) and opens the browser on the login page once the gateway answers. `stop-bank.ps1` ("Stop Bank") stops it too, with its child processes (npm starts node under it).
- Faster start: measure it first (nothing running, plugged in, 3 runs). Then try class data sharing for the five services (AppCDS: a cache of loaded classes, made once after each build) and keep it only if it saves at least 20 %.
- **Refs:** §17
- **Done when:** with nothing running, one double-click on "Start Bank" ends with the login page open in the browser and a login works; one double-click on "Stop Bank" leaves ports 3306, 5672, 8080–8084, 9411, 1025 and 5173 all closed; the start times before and after are written in §17.

### [x] 7B.1 Charts
- Add `@mui/x-charts`. A shared `ChartCard` (title, loading skeleton, empty text, error text) and a text summary next to each chart. Chart colours come from the theme.
- **Refs:** §15 "Second round"
- **Done when:** tests show a `ChartCard` in its four states (loading, empty, error, data), the data one drawing a small line chart from an MSW answer.

### [x] 7B.2 Split the bundle
- Load each page with `React.lazy` + `Suspense` (one shared page skeleton while it loads); the charts library only with the pages that use it.
- **Refs:** §15 "Second round"
- **Done when:** `npm run build` prints no chunk-size warning, and the login page loads no back-office or chart code (checked in the browser's network list).

### [x] 7B.3 Design pass
- One theme file (colours, type scale, spacing, shape). A `PageHeader` (title, help line, main action), skeleton loading, one empty-state style, used on every page.
- **Refs:** §15 "Second round"
- **Done when:** every page uses `PageHeader` and the shared loading and empty states (a test lists the routes and checks each one), and the demo checklist still passes by eye.

### [x] 7B.4 Dark mode
- Follows the computer's setting; a switch in the top bar overrides it, kept in `localStorage`. Charts and status colours stay readable in both.
- **Refs:** §15 "Second round"
- **Done when:** tests: the system setting is followed, the switch wins, and the choice survives a reload; checked live on the dashboard and a statement.

### [x] 7B.5 Phone layout
- Below 600 px: the side menu becomes a drawer, wide tables become one card per row (customer pages first, then the back office).
- **Refs:** §15 "Second round"
- **Done when:** steps 4 and 6 of `docs/DEMO.md` work at 375 px wide in the browser with no sideways scrolling.

## Numbers from the server

### [x] 7B.6 Balance history endpoint
- `GET /api/accounts/{id}/balance-history?days=90` in ledger-service: the balance at the end of each bank day, from the postings with one grouped query (§8 Accounts). Owner or staff; anyone else gets a 404 like an unknown account.
- **Refs:** §8 Accounts, §3 Core rules (rule 7, time)
- **Done when:** integration tests: each day's value equals the statement's last `balanceAfter` of that day; empty days repeat the day before; a day around midnight lands on the right bank day; another customer gets a 404. Timed on demo account 810 (about 15,500 postings) and the time written in the task's commit message.

### [x] 7B.7 Monthly summary endpoint
- `GET /api/accounts/{id}/monthly-summary?months=12`: money in, money out and number of postings per calendar month, zero-filled (§8 Accounts).
- **Refs:** §8 Accounts
- **Done when:** integration tests: the totals equal the sums of the statement for each month (credits and debits apart, reversals included), months with nothing are 0, and 0 or 25 months is a 400.

## Dashboards

### [x] 7B.8 Customer dashboard: balances
- On the customer home: the total of all accounts at the top, and on each account card its balance over 90 days (7B.6). The statement page shows the same chart for its account.
- **Refs:** §15 "Second round"
- **Done when:** for demo customer 0796, the chart's last point equals the card's balance and three days picked by hand match MySQL.

### [x] 7B.9 Customer dashboard: activity
- Money in and out per month (7B.7, bar chart), the latest 5 transfers with their status, and a banner when an alert waits for "Was this you?".
- **Refs:** §15 "Second round"
- **Done when:** in the browser, a new transfer appears in the latest five and in this month's bar after a reload; the banner shows for an open alert and is gone once it is answered.

### [x] 7B.10 Staff dashboard
- The back-office home shows tiles for what waits for this person: KYC to review, cash approvals (not your own requests), held transfers, open alerts by severity. Each tile links to its page; a tile shows only if the person's role may open that page (§15 menu rule). Fetched again every 30 s.
- **Refs:** §15 "Second round", §15 back-office shell
- **Done when:** live, each tile's count equals the number on its page; a new KYC signup shows on the tile within 30 s.

### [x] 7B.11 Admin dashboard
- Charts from `/api/admin/stats` (completed volume per day for 30 days, transfers by status, accounts per product) and `/api/fraud/stats` (alerts by severity and status, false-positive rate, top rules); the last reconciliation run with a link to the list.
- **Refs:** §8 Journal and admin, §9 (fraud stats)
- **Done when:** in the browser, the volume of three days picked by hand matches MySQL and the alert counts match the Fraud alerts page.

## Gaps left by Phase 7

### [ ] 7B.12 Notification links
- `GET /api/transfers/by-reference/{reference}` in ledger-service, and the route `/transfers/ref/{reference}` that uses it; `/alerts/{alertId}` opens the customer's alerts page with that alert marked. The notification links (§10) point to these.
- **Refs:** §8 Transfers, §10, §15 Notifications
- **Done when:** opening each kind of customer notification from the inbox lands on a real page (no 404), checked live; another customer's reference is a 404 (test).

### [ ] 7B.13 Reactivate a product
- `GET /api/products?includeInactive=true` and `PUT /api/products/{id}/activate` (ADMIN); the products admin page lists inactive products and has Reactivate.
- **Refs:** §8 Products
- **Done when:** in the browser, a deactivated product is reactivated and shows again on the public products list.

### [ ] 7B.14 Edit my profile
- An Edit form on `/profile` for `PUT /api/users/me`: after KYC is VERIFIED, name and date of birth are read-only (the form says why); field errors from the server land under their fields.
- **Refs:** §7 (users API), §15 Profile
- **Done when:** in the browser, a changed phone number shows after a reload and in MySQL; a verified customer can't change their name (test).

### [ ] 7B.15 Service health
- Gateway route `/api/admin/health/{service}` → that service's `/actuator/health` (status only, §15 "Second round"); a health panel on the admin dashboard (UP / DOWN per service, asked every 30 s).
- **Refs:** §15 "Second round", §3 (gateway)
- **Done when:** with the bank running all five show UP; stop the notification service and its tile turns DOWN within 30 s while the others stay UP.

## Finish

### [ ] 7B.16 Demo again, with screenshots
- Update `docs/DEMO.md` for the dashboards and run it again, once at 375 px wide too. Save screenshots of the main screens (light and dark) in `docs/screenshots/` for the README (8.1).
- **Done when:** the demo passes on both sizes and the screenshots exist.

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

---

# Phase 9 — Data foundation

The first phase of the master's project (PFE): the data that Phase 10's models will learn from (§21). It follows trimester 1: Python, statistics, pre-processing, data visualisation, BPM, open data.

Rules for this phase:
- Python-only tasks are checked with `pytest` and `ruff check` in `data/` (locally and in CI); `mvn verify` only when a task changes Java code or a bank script (9.7, 9.8).
- Tasks marked **(you lead)** are yours to write: they are what the jury will question you on. Claude explains, reviews and helps, but doesn't write them for you.
- Nothing big runs without a measurement first: a small run, its time, disk and memory, then the user's OK.

## Setup

### [ ] 9.1 Python project
- `data/` with the `bankdata` package, `tests/`, `notebooks/`, `out/`; `data/.venv` and `data/out/` git-ignored; `requirements.txt` with pinned versions (pandas, pyarrow, numpy, scipy, scikit-learn, imbalanced-learn, prefect, matplotlib, seaborn, jupyter, SQLAlchemy + PyMySQL, PyYAML, pytest, ruff); `data/README.md` (how to create the venv and run the checks). Pick the Python version first (§21: the newest one the libraries ship wheels for). A second GitHub Actions job runs `pytest` and `ruff check`.
- **Refs:** §21 "Where it lives", §13 (CI)
- **Done when:** `pip install -r requirements.txt` installs with no compiling; a smoke test writes and reads back a small Parquet file with a `decimal(19,2)` column; both checks pass locally and in GitHub Actions.

### [ ] 9.2 Data contract
- `bankdata/schema.py`: the five tables of §21 (columns, types, which can be null, allowed values) and `validate(frame, table)`.
- **Refs:** §21 "One data contract"
- **Done when:** tests: a valid table passes; a missing column, a float amount, a negative amount, an unknown status, a time without a zone, and `is_fraud` true with no pattern each fail with a clear message.

### [ ] 9.3 Open data calibration (you lead)
- Find usable figures (Bank Al-Maghrib payment statistics, HCP population and income) and write them into `data/calibration.yaml` (segments, income bands, transfers per month, amount ranges, hours, and the cost model's numbers: staff cost of one alarm, cost of a held good transfer) with `docs/data/SOURCES.md` (link, date read, which number it gave).
- **Refs:** §21 "The generator", "Money, not only accuracy"
- **Done when:** every number in `calibration.yaml` has a line in `SOURCES.md`, either a source or the word "assumption" with a reason; a test loads the file and checks it is complete.

## The data

### [ ] 9.4 Generator: normal customers
- `bankdata/generate.py`: customers, accounts and a year of normal activity from `calibration.yaml` (salary, bills, rent, regular contacts, cash deposits and withdrawals, daily and monthly rhythm), one month at a time to Parquet, one seed.
- **Refs:** §21 "The generator", "One data contract"
- **Done when:** tests: output passes `validate`; same seed → identical files; no account below zero; money in = money out across all accounts. A run of 100,000 transfers is measured (time, disk, peak memory) and written in `docs/results/phase-9.md`.

### [ ] 9.5 Generator: fraud patterns
- ACCOUNT_TAKEOVER, MONEY_MULE and STRUCTURING planted on top of normal activity (§21 table), labelled with `is_fraud` and `fraud_pattern`; rate set in the calibration (default 0.5 %).
- **Refs:** §21 "The generator"
- **Done when:** tests: each pattern on its own shows its signs (takeover: large amounts to new recipients within an hour; mule: many senders in, money out within hours; structuring: amounts just under a threshold); the overall fraud rate is within 10 % of the setting; the rules of 9.4 still hold.

### [ ] 9.6 The full run
- Use the 100,000 measurement to estimate the full run (target 5 million transfers) and tell the user the time and disk use; run it only after their OK, plugged in, with the bank stopped.
- **Refs:** §21 "The generator" (size)
- **Done when:** the files exist in `data/out/generated/`, every month passes `validate`, and the real time, disk use and peak memory are in `docs/results/phase-9.md`.

### [ ] 9.7 Export from the bank, pseudonymised
- MySQL user `analytics_reader` (SELECT only on the needed tables of `ledger_db` and `fraud_db`; the SQL in `scripts/`, password from `ANALYTICS_DB_PASSWORD`, added to `.env.example`); `bankdata/export.py` writes the same tables with `source = bank`, labels from resolved alerts, pseudonymised as §21 says (keyed hash with `ANALYTICS_PSEUDO_KEY`, also added to `.env.example`; birth year only; descriptions masked or dropped). `docs/data/PRIVACY.md` lists every exported column, why it is needed and how it is protected.
- **Refs:** §21 "Export from the bank", "Privacy (pseudonymised export)", §17
- **Done when:** the export of the dev database passes `validate`; tests: no column outside `PRIVACY.md` is written, the same customer gets the same pseudonym in every table, a different key gives different pseudonyms, and a description with a name and a phone number comes out masked; its transfer count and total amount per status equal MySQL's (checked by a query written in the task); the user cannot write (an INSERT is refused); `mvn verify` passes.

### [ ] 9.8 A sample through the real bank
- A script replays about 5,000 generated transfers (some fraud of each pattern) through the gateway with demo customers (§17 Demo data), then exports them (9.7). `bankdata/cost.py` (§21 cost model) counts what the current rules cost on that sample.
- **Refs:** §21 "Why the bank's own data is not enough", "Money, not only accuracy", §17 (Demo data)
- **Done when:** every replayed transfer ends in a final status; reconciliation is OK afterwards; the exported rows match the generated ones (accounts mapped, amounts, order); tests of `cost.py` on small hand-made cases (worked out by hand); how many planted frauds the current rules held or blocked, their precision and recall, and their cost in MAD (missed fraud amounts + false alarms) are written in `docs/results/phase-9.md` (a first look at the rules' weak spots, and the baseline every model will be compared to).

## Understanding it

### [ ] 9.9 Exploration notebook (you lead)
- `notebooks/01-exploration.ipynb` on the generated data and the bank export: descriptive statistics, distributions (amounts, hours, days), fraud vs normal, each pattern, outliers, correlations, with a short written conclusion under each chart.
- **Refs:** §21 (statistics and data visualisation modules)
- **Done when:** the notebook runs from top to bottom with `jupyter nbconvert --execute`, and it answers in words: the fraud rate per pattern, which signs separate fraud from normal, and how the generated data differs from the bank's real data.

### [ ] 9.10 Statistical tests (you lead)
- `notebooks/02-statistical-tests.ipynb`: fraud vs normal (Mann-Whitney U with effect size for numbers, chi-square with Cramér's V for categories), generated vs real bank data (Kolmogorov-Smirnov on amounts and hours), on a fixed-seed sample of 100,000 rows.
- **Refs:** §21 "Statistical tests"
- **Done when:** each test has its question, why this test fits, the result and its meaning in one or two sentences (including "significant but too small to matter" where that is the case); the notebook runs from top to bottom.

### [ ] 9.11 BPMN of three workflows (you lead)
- KYC review, cash operation with four-eyes approval, fraud alert review, in `docs/bpmn/` (`.bpmn` + `.png`).
- **Refs:** §21 "Workflows (BPM)", §7, §8, §9
- **Done when:** the three diagrams exist; each task, gateway and end state is checked against DESIGN together (nothing the API doesn't do, nothing it does missing).

## Ready for Phase 10

### [ ] 9.12 Features
- `bankdata/features.py`: the first feature set of §21, computed point in time.
- **Refs:** §21 "Features (point in time)"
- **Done when:** tests on small hand-made tables: each feature equals the value worked out by hand; a leakage test changes a later transfer and checks that no earlier transfer's features change; features for the 5 million rows are computed and their time written in `docs/results/phase-9.md`.

### [ ] 9.13 Pre-processing choices (you lead)
- In `notebooks/03-preprocessing.ipynb`: missing values, outliers, scaling, encoding, which features to keep and why. The chosen steps go into `bankdata/preprocess.py`.
- **Refs:** §21 "Features (point in time)", "Training data"
- **Done when:** each choice has a sentence of reason in the notebook; `preprocess.py` has a test per step; the notebook runs from top to bottom.

### [ ] 9.14 Training sets
- `bankdata/datasets.py`: split by time (train / validation / test months), then the three imbalance options on the training set only (class weights, undersampling, SMOTE), saved to `data/out/datasets/`.
- **Refs:** §21 "Training data"
- **Done when:** tests: no test month in train; every test row is later than every train row; the validation and test fraud rates are untouched; resampling never touches validation or test.

### [ ] 9.15 Dashboard
- `analytics_db` (its own MySQL user), `bankdata/summaries.py` filling the summary tables from the Parquet files, Metabase with one dashboard: volume per day, fraud rate per pattern, per hour and per segment, amount bands. How to start Metabase is in `data/README.md`.
- **Refs:** §21 "Dashboard"
- **Done when:** the dashboard shows the generated data; three numbers picked by hand equal the same numbers computed in pandas; running `summaries.py` twice gives the same tables.

### [ ] 9.16 The whole pipeline as one Prefect flow
- `bankdata/flow.py`: generate → validate → features → training sets → summaries as Prefect tasks, with the settings as flow parameters, one retry per step, later steps stopped when a step fails, and steps skipped when their inputs haven't changed. `data/README.md` says how to run it and how to open the Prefect UI (port checked against the port map first).
- **Refs:** §21 "The pipeline as a workflow (Prefect)"
- **Done when:** `python -m bankdata.flow` on a small size runs every step without a Prefect server (also in CI); a test makes validation fail and checks that features and training sets are not written; a second run with nothing changed skips every step; one full run is shown in the Prefect UI and a screenshot saved in `docs/screenshots/`.

### [ ] 9.17 Phase summary
- Finish `docs/results/phase-9.md`: data sizes, fraud rate per pattern, generation and feature times, the main findings of 9.9 and 9.10, what 9.8 showed about the rules (with their cost in MAD), the privacy choices of 9.7, and the open questions for Phase 10.
- **Done when:** someone who did not follow Phase 9 understands from this file what data exists, how it was made and what it shows.

---

# Phase 10 — Big data and machine learning

The heart of the PFE: rules vs machine learning, on big data, with a model running live in shadow mode (§22). It follows trimester 2: Hadoop ecosystem, Spark, ML algorithms, data and text mining, NLP.

Rules for this phase:
- Same as Phase 9: `pytest` and `ruff check` in `data/` (and in `scoring-service/`); `mvn verify` only for tasks that change Java code or a bank script (10.17, 10.18). Tasks marked **(you lead)** are yours to write.
- Spark jobs have tests in local mode; the runs that go into the report are on YARN.
- **The test months are touched once**, in task 10.15. Before that, every choice uses the validation months.
- Nothing big runs without a small measured run first and the user's OK.

## Platform

### [ ] 10.1 WSL2 and Ubuntu
- The user installs WSL2 with Ubuntu (`wsl --install -d Ubuntu`, admin, restart). Then `.wslconfig` (mirrored networking, 12 GB, 8 processors), JDK 17 and Python inside Ubuntu, the new ports added to the port map, and a "Data platform" part in §17 (what is installed where, how to start it).
- **Refs:** §22 "Where the big data tools run: WSL2"
- **Done when:** a small web server started in Ubuntu answers on `localhost` from Windows, and the bank's gateway (8080) answers from Ubuntu; `wsl --shutdown` then a new start keeps the settings.

### [ ] 10.2 Hadoop: HDFS and YARN
- Hadoop 3 in pseudo-distributed mode (replication 1), `scripts/start-data.ps1` / `stop-data.ps1` (started only if their port is closed, like Start Bank).
- **Refs:** §22 "The Hadoop ecosystem", ports table
- **Done when:** a Parquet file from Phase 9 is put into HDFS from Windows and read back identical (same checksum); YARN runs Hadoop's example `pi` job and it shows in the 8088 UI; Stop leaves ports 9000, 9870 and 8088 closed.

### [ ] 10.3 Kafka and Redis
- Kafka in KRaft mode (one broker) and Redis in Ubuntu, added to the start/stop scripts; topics `bank.transfers` and `bank.fraud` (6 partitions, keyed by sending account, 7 days).
- **Refs:** §22 "Streams: Kafka", "Features: batch and streaming"
- **Done when:** a Python script on Windows writes 1,000 keyed messages and reads them back, each account's messages in order; Redis answers `PING` from Windows; Stop leaves 9092, 9093 and 6379 closed.

### [ ] 10.4 Spark
- Spark with PySpark in Ubuntu, the Kafka connector, `spark-submit` to YARN; one test setup for local mode in `data/spark/tests/`.
- **Refs:** §22 "The Hadoop ecosystem"
- **Done when:** one job counts the Phase 9 transfers in HDFS on YARN, and the count equals the pandas count; the same job passes as a local-mode test.

## The lake

### [ ] 10.5 Lake zones and tables
- `/lake/raw`, `/lake/clean`, `/lake/features`; a job loads Phase 9 output into raw, validates it into clean (the §21 contract in Spark), and declares Spark SQL tables over clean.
- **Refs:** §22 "The Hadoop ecosystem", §21 "One data contract"
- **Done when:** a broken file stays in raw with the reason logged and never reaches clean (test); SQL on the tables gives the same totals per month as pandas; the load time of the full data on YARN is written in `docs/results/phase-10.md`.

### [ ] 10.6 Batch features in Spark
- `data/spark/features.py`: Phase 9's features with window functions, written to `/lake/features`.
- **Refs:** §22 "Features: batch and streaming", §21 "Features (point in time)"
- **Done when:** on a sample, every feature equals the pandas one from 9.12 (test); the leakage test of 9.12 passes on the Spark code too; the full run's time on YARN is written down next to the pandas time.

## Streams

### [ ] 10.7 RabbitMQ → Kafka bridge
- `data/bridge/`: queue `data.bridge` bound to the transfer and fraud events, written to Kafka, RabbitMQ acknowledged only after Kafka confirmed; duplicates removed downstream by `eventId`.
- **Refs:** §22 "Streams: Kafka", §5.5, §11
- **Done when:** with the bank running, 100 transfers all arrive in `bank.transfers`; stopping Kafka in the middle, then starting it again, loses none of them (some may arrive twice, and the downstream count without duplicates is exactly 100).

### [ ] 10.8 Replayer
- `data/replay/`: generated transfers from the lake into Kafka at a chosen speed, keyed by account, in time order per account.
- **Refs:** §22 "Streams: Kafka"
- **Done when:** one generated month replayed at a set speed arrives complete (count equal), each account's transfers in order (test); the highest rate reached on this PC is written down.

### [ ] 10.9 Streaming features into Redis
- Spark Structured Streaming from Kafka: the per-account and per-recipient windows of 10.6, 10-minute watermark, written to Redis; late events counted.
- **Refs:** §22 "Features: batch and streaming"
- **Done when:** after a replayed month, the Redis features of 100 random accounts equal the batch features at the same moment (skew test); the delay between a transfer entering Kafka and its effect in Redis is measured (p50, p95) and written down.

## Detection

### [ ] 10.10 Rules baseline at scale
- `bankdata/rules.py`: the five rules of §9 in Python, run on the validation months, scored with the cost model.
- **Refs:** §22 "Detectors compared" (1), §9 Rules, §21 cost model
- **Done when:** on the sample of 9.8, every Python decision equals the Java one (test); the rules' precision, recall, PR-AUC and cost on the validation months, per pattern, are in `docs/results/phase-10.md`.

### [ ] 10.11 Descriptions and NLP (you lead)
- The generator adds descriptions (French, English, Darija in Latin letters) with a noisy fraud signal (§22); a notebook builds TF-IDF + Logistic Regression and tests whether words add to the other features.
- **Refs:** §22 "Descriptions for NLP", "Detectors compared" (5)
- **Done when:** a test checks the noise (fraud words appear in some normal transfers, and some fraud has none); the notebook shows the text model alone and added to the features, on validation months, with a written conclusion.

### [ ] 10.12 Segments and anomalies (you lead)
- K-Means customer segments (choice of k explained), the segment as a feature; Isolation Forest as an unsupervised detector.
- **Refs:** §22 "Detectors compared" (2, 6)
- **Done when:** the notebook describes each segment in words, compares the found segments with the generator's real ones, and gives Isolation Forest's precision, recall, PR-AUC and cost on validation months.

### [ ] 10.13 Supervised models (you lead)
- MLflow set up (local, SQLite, 5000); Logistic Regression, Random Forest and XGBoost, each with the three imbalance options; settings and threshold chosen on validation months by cost.
- **Refs:** §22 "Detectors compared" (3), "Rules for a fair comparison"
- **Done when:** every run is in MLflow with its settings, metrics and model; the notebook explains each choice in a sentence; the best model of each kind is registered with a version; no code reads the test months (a test checks the loader refuses them before 10.15).

### [ ] 10.14 Spark MLlib at scale
- Gradient-boosted trees in Spark MLlib on the full training months, on YARN; compared with XGBoost from 10.13.
- **Refs:** §22 "Detectors compared" (4)
- **Done when:** the MLlib model is in MLflow; training time and validation results of MLlib and scikit-learn/XGBoost are side by side in `docs/results/phase-10.md`, with a sentence on when each is the better choice.

### [ ] 10.15 The final comparison
- Unlock the test months once and score every detector (rules, Isolation Forest, LR, RF, XGBoost, MLlib, best + text) with the settings fixed on validation.
- **Refs:** §22 "Rules for a fair comparison"
- **Done when:** the comparison table (precision, recall, PR-AUC, cost in MAD, time per transfer; overall and per pattern) is in `docs/results/phase-10.md`, produced by one script that can be run again and gives the same numbers; the date the test months were unlocked is written down.

## Live

### [ ] 10.16 scoring-service
- `scoring-service/` (FastAPI, 8085): `POST /internal/score`, service key, model version from MLflow, features from Redis plus the request; `featuresFresh: false` when Redis is down. A k6 script for its speed.
- **Refs:** §22 "Serving: scoring-service", §6.2
- **Done when:** tests: a call without the key is 401; the score equals the model's score on the same features computed offline; Redis down still gives an answer; k6 shows p95 under 50 ms (number written down).

### [ ] 10.17 Shadow mode in fraud-service
- `fraud.model.mode` (`OFF` default, `SHADOW`), the scoring call after the pre-check's answer on its own small pool (queue 1,000, 300 ms timeout, circuit breaker), Flyway migration for `model_scores`, metrics `model.shadow{result}`.
- **Refs:** §22 "Shadow mode in fraud-service", §9
- **Done when:** tests: in `OFF` scoring-service is never called; in `SHADOW` the pre-check's answer and timing are the same as in `OFF` with scoring-service slow (2 s) or down; a full queue skips and counts; each scored check has one `model_scores` row; `mvn verify` passes.

### [ ] 10.18 The shadow run
- With the bank, the bridge, streaming features, Redis and scoring-service running in `SHADOW`: replay generated behaviour (with planted fraud) through the real bank. Size measured on 1,000 first, then agreed with the user.
- **Refs:** §22 "Shadow mode in fraud-service", task 9.8
- **Done when:** reconciliation is OK; nearly every check has a model score (skipped ones counted); rules and model are compared on the same transfers with the cost model, and the effect of features that were not fresh yet is shown; written in `docs/results/phase-10.md`; `mvn verify` passes if any script of the bank changed.

## Finish

### [ ] 10.19 Flow and phase summary
- The Prefect flow of 9.16 extended: load the lake, batch features, train, evaluate on validation. `docs/results/phase-10.md` finished.
- **Refs:** §22 "What Phase 10 hands to Phase 11", §21 "The pipeline as a workflow (Prefect)"
- **Done when:** one command runs the flow on a small size without errors (also in CI, local mode); someone who did not follow Phase 10 understands from `phase-10.md` the main result, how it was measured, its limits, and what Phase 11 should try.

---

# Phase 11 — Deep learning, graphs, NoSQL and cloud

What classic ML can't see (the order of transfers, the network of payments), plus explanations, monitoring and a cloud demo (§23). It follows trimester 3: deep learning, social networks, NoSQL, cloud computing.

Rules for this phase:
- Same as Phases 9–10: `pytest` and `ruff check` for Python; `mvn verify` for tasks that change Java code, a bank script or the frontend's API use (11.1, 11.2, 11.11, 11.12, 11.16), and `npm run check` for the frontend task (11.12). Tasks marked **(you lead)** are yours to write.
- **Hold-out 2 is opened once**, in task 11.17. Before that, every choice uses validation months.
- Anything that costs cloud credit is started only with the user's OK, and stopped after.

## Docker

### [ ] 11.1 Images
- Docker Desktop (WSL2 backend; the user installs it if it isn't working yet). One image per service and for scoring-service, the frontend build served by Caddy (`/api` and `/auth` to the gateway); GitHub Actions builds them and pushes to the GitHub Container Registry. New ports added to the port map.
- **Refs:** §23 "Docker comes in"
- **Done when:** every image builds in CI and is under the size written in the task (measured on the first build); each starts and answers its health check; `mvn verify` passes.

### [ ] 11.2 The whole bank in compose
- `deploy/compose.yaml` (MySQL, RabbitMQ, the five services, scoring-service, Caddy), secrets from `.env`; `deploy/compose.data.yaml` (Neo4j, MongoDB). The README (8.1) gets the compose way next to the one-click scripts.
- **Refs:** §23 "Docker comes in", §17
- **Done when:** on a machine state with nothing running, `docker compose up` gives a working bank on `https://localhost:8443`; the e2e `.http` files pass against it; `docker compose down` then `up` keeps the data (volumes); `mvn verify` passes.

## Deep learning

### [ ] 11.3 Hold-out 2: adapted fraud
- The generator makes three months after the old ones: changed pattern shares, structuring under the learned thresholds, the new FAKE_INVOICE pattern, a small shift in normal behaviour. Loaded into the lake; locked like the test months.
- **Refs:** §23 "New data the models have never seen"
- **Done when:** tests: the new months pass `validate`, FAKE_INVOICE shows its signs, the pattern shares differ as configured; the loader refuses hold-out 2 before task 11.17.

### [ ] 11.4 Sequence dataset
- PyTorch `Dataset` of the last 20 transfers per sending account before each transfer (padded when shorter), from the lake's features.
- **Refs:** §23 "Deep learning"
- **Done when:** tests on hand-made accounts: the sequence is the 20 earlier transfers in order, never the current or a later one (leakage test), and short histories are padded and masked; one epoch's time on the sample is measured and written down.

### [ ] 11.5 LSTM (you lead)
- An LSTM fraud scorer; architecture, sequence length and imbalance handling chosen on validation months; tracked in MLflow; scored with the cost model.
- **Refs:** §23 "Deep learning", §22 "Rules for a fair comparison"
- **Done when:** the notebook explains each choice and shows the learning curves (train vs validation loss); validation results per pattern are next to XGBoost's in `docs/results/phase-11.md`.

### [ ] 11.6 Autoencoder (you lead)
- Trained on normal transfers only; reconstruction error as the score; threshold by cost on validation; compared with Isolation Forest.
- **Refs:** §23 "Deep learning"
- **Done when:** the notebook shows the error for normal vs fraud and per pattern, and the comparison with Isolation Forest, with a written conclusion.

## Graphs

### [ ] 11.7 The payment graph in Neo4j
- Neo4j Community + Graph Data Science from `compose.data.yaml`; a job builds accounts and `PAID` relationships (count, total, first and last date) from the lake, month by month.
- **Refs:** §23 "Graphs"
- **Done when:** the number of accounts and the total paid in Neo4j equal the lake's for each month (test); loading the full data is timed and written down.

### [ ] 11.8 Rings and key accounts (you lead)
- Weakly connected components, Louvain, PageRank, degree, short-window fan-in / fan-out; a notebook shows what they find.
- **Refs:** §23 "Graphs"
- **Done when:** the notebook reports how many planted mule rings are found (and how many false ones), shows one ring as a picture from Neo4j Browser, and explains each algorithm in two sentences.

### [ ] 11.9 Graph features in the model
- Graph features as of the end of the previous day, added to the best Phase 10 model; compared with and without them, per pattern.
- **Refs:** §23 "Graphs"
- **Done when:** a test checks that a transfer's graph features use only the days before it; validation results with and without graph features are in `docs/results/phase-11.md`, with a sentence on which pattern gained.

## NoSQL and explanations

### [ ] 11.10 MongoDB case files
- MongoDB Community from `compose.data.yaml`; one document per flagged transfer (transfer, features, model reasons, graph neighbourhood, rules' answer) written by a flow step; indexes for the staff questions (by account, by date, by pattern).
- **Refs:** §23 "NoSQL: three families"
- **Done when:** every flagged transfer of a validation month has exactly one case file (count test); the three staff questions are answered by indexed queries (checked with `explain`); running the step twice doesn't duplicate.

### [ ] 11.11 SHAP reasons in scoring-service
- scoring-service returns the top 3 reasons in plain words; `model_scores.reasons` (JSON, Flyway migration in fraud-service).
- **Refs:** §23 "Explanations (SHAP)"
- **Done when:** tests: the three reasons are the three largest SHAP values; each feature has its wording; p95 time still under 50 ms with reasons (k6); reasons are saved with the score; `mvn verify` passes.

### [ ] 11.12 "Model's view" on the alert page
- `GET /api/fraud/alerts/{id}/model-view` in fraud-service (EMPLOYEE, ADMIN; 404 without a score); a panel on the staff alert page with score, version and reasons.
- **Refs:** §23 "Explanations (SHAP)", §15 (task 7.26)
- **Done when:** tests for the endpoint (roles, 404) and the panel (score, reasons, no-score state); checked live on an alert from the shadow run; `mvn verify` and `npm run check` pass.

## MLOps

### [ ] 11.13 Drift monitoring
- A Prefect step computing PSI per feature and for the score, each month against the training months, with warnings over 0.2.
- **Refs:** §23 "Monitoring and the feedback loop"
- **Done when:** tests: PSI of identical data is 0 and of a known shift equals the value worked out by hand; run on the validation months and then on hold-out 2's **features only** (no labels read), it flags the shifted features; results in `docs/results/phase-11.md`.

### [ ] 11.14 Feedback loop, champion / challenger
- A flow that adds staff decisions (pseudonymised bank export) and new labels to the training data, retrains the challenger, compares it with the champion on the latest validation month, and asks the user before promoting.
- **Refs:** §23 "Monitoring and the feedback loop"
- **Done when:** one full loop runs; the challenger is registered in MLflow; promotion needs an explicit yes (test: the flow stops and waits without it); going back to the old version is one setting, tried once.

### [ ] 11.15 Fairness check (you lead)
- Flag rate, false-positive rate and recall per age band, city and segment for the best model, on validation months.
- **Refs:** §23 "Fairness check"
- **Done when:** the notebook shows the table, explains every large gap or fixes its cause, and says what the check does not cover.

## Decision and final result

### [ ] 11.16 Hybrid mode (only if the shadow run showed a gain)
- `fraud.model.mode = HYBRID`: the model may only raise ALLOW to REVIEW, within 100 ms inside the pre-check; past that, the rules alone. Skipped, with the reason written, if task 10.18 showed no gain.
- **Refs:** §23 "Hybrid mode", §9
- **Done when:** tests: the model never lowers or blocks; a slow or down scoring-service gives the rules' answer within the pre-check's 300 ms; `OFF` and `SHADOW` behave as before; `mvn verify` passes.

### [ ] 11.17 The second comparison
- Open hold-out 2 once and score every detector with its settings fixed: rules, Phase 10's best, LSTM, autoencoder, graph-enhanced model, hybrid (if built).
- **Refs:** §23 "New data the models have never seen", §22 "Rules for a fair comparison"
- **Done when:** the table (precision, recall, PR-AUC, cost in MAD, time; overall, per pattern, FAKE_INVOICE apart) is in `docs/results/phase-11.md` from one script that gives the same numbers when run again; how much each detector lost between the old test months and hold-out 2 is shown; the opening date is written down.

## Cloud

### [ ] 11.18 Cloud demo
- The user creates the Azure for Students account. One Linux VM with `compose.yaml` from the registry images; Caddy with Let's Encrypt on the free Azure DNS name; only 80 and 443 open, SSH by key; budget alert at 25 % and 75 %, nightly auto-shutdown; `scripts/cloud-start.ps1` / `cloud-stop.ps1` (start, deallocate). Generated demo customers only.
- **Refs:** §23 "Cloud: a demo that costs nothing"
- **Done when:** the demo checklist (`docs/DEMO.md`) passes on the HTTPS address; a port scan from the PC finds only 80 and 443 (and 22 for this IP only, if kept); after `cloud-stop.ps1` the VM shows "deallocated"; the cost of one day running is read from Azure and written down.

## Optional and finish

### [ ] 11.19 Local assistant (optional)
- Ollama with a small free-licence model writes a draft summary of a MongoDB case file for staff; facts only from the case file; shown as a draft next to them.
- **Refs:** §23 "Local assistant (optional, last)"
- **Done when:** for 20 case files, every fact in the summary is in the case file (checked by hand and listed); the time per summary on this PC is written down; or the task is marked skipped with the reason.

### [ ] 11.20 Flow update
- The Prefect flow covers the Phase 11 steps (sequences, graph build, graph features, case files, drift, challenger).
- **Refs:** §21 "The pipeline as a workflow (Prefect)"
- **Done when:** one command runs the flow on a small size without errors (also in CI where it doesn't need Neo4j or MongoDB, with those steps skipped and said so).

### [ ] 11.21 Phase summary
- Finish `docs/results/phase-11.md`: the second comparison, deep learning and graph findings, the NoSQL comparison, drift, fairness, hybrid decision, cloud address and cost.
- **Done when:** someone who did not follow Phase 11 understands from this file what was tried, what worked, what didn't, and why.

---

# Phase 12 — The PFE: report, slides and defense

The finish line (§24). Little code: the work is writing, checking and rehearsing.

Rules for this phase:
- **The report is the user's writing** (every writing task is **(you lead)**). Claude explains, checks numbers, reviews drafts, makes figures and plays the jury.
- No number is typed by hand: it comes from `report/build_figures.py`.
- No reference is added that the user hasn't found and read.
- Check: `pytest` for `build_figures.py`; the report compiles with no errors or missing references.

## Preparation

### [ ] 12.1 Rules, template and plan
- The user gets the school's rules (length, language, abstracts, template, AI-use policy, defense length) and shares them; `report/` set up from the template (or LaTeX with MiKTeX if none); the outline of §24 adapted; a Gantt chart of the real phases from `git log`.
- **Refs:** §24 "The report is the user's own writing", "Tools", "Report outline"
- **Done when:** the report compiles with every chapter title and the Gantt chart; the outline is sent to the supervisor and their answer noted.

### [ ] 12.2 Figures and tables from one script
- `report/build_figures.py`: every chart and table of the report from `docs/results/` and MLflow, into `report/figures/`, same style everywhere (the dataviz module).
- **Refs:** §24 "One source for every number"
- **Done when:** one command rebuilds every figure; tests: each table's numbers equal the result files; running it twice gives identical files.

### [ ] 12.3 Literature review (you lead)
- Search Google Scholar, arXiv and publishers' sites; read and file each source in Zotero (notes: method, data, results, what the project takes); BibTeX into `report/`.
- **Refs:** §24 "State of the art: only real, read sources"
- **Done when:** every topic of chapter 3 has its sources (the count the supervisor expects, or at least 25 in total); each has a link or DOI that opens, and a note in Zotero.

### [ ] 12.4 Diagrams
- draw.io diagrams: the whole system, the bank's services, the data platform (lake, Kafka, Spark, Redis), the ML life cycle (train, register, serve, shadow, monitor, retrain).
- **Refs:** §24 "Tools", §3, §22, §23
- **Done when:** the four diagrams are in `report/diagrams/` (`.drawio` and PDF) and each box matches something that exists in the repository (checked together).

## Writing (you lead)

### [ ] 12.5 Chapters 1–3: introduction, context, state of the art
- **Refs:** §24 "Report outline" (1–3)
- **Done when:** the draft is complete; Claude's review comments are answered; every claim about others' work has a reference.

### [ ] 12.6 Chapters 4–5: the platform and the data
- **Refs:** §24 "Report outline" (4–5), Phase 9 results
- **Done when:** the draft is complete and reviewed; the platform chapter stays short (the bank is the stage, not the subject); every number comes from `report/figures/`.

### [ ] 12.7 Chapters 6–8: architecture, experiments, production
- **Refs:** §24 "Report outline" (6–8), Phase 10 and 11 results
- **Done when:** the draft is complete and reviewed; each result table says how it was measured (which months, which settings) and what it means; the limits are said where they apply, not only at the end.

### [ ] 12.8 Conclusion, abstracts, annexes
- Conclusion and perspectives; the abstracts in the languages the school asks; annexes of §24.
- **Refs:** §24 "Report outline" (9, annexes)
- **Done when:** the conclusion answers the PFE's question with its numbers; each abstract fits its length limit; the annexes are complete.

### [ ] 12.9 Full review and the supervisor
- A check that lists every number in the text and compares it with `build_figures.py`'s output; every figure and table cited in the text; spelling and grammar pass; the supervisor's review and the changes it brings.
- **Refs:** §24 "One source for every number"
- **Done when:** the number check finds no difference; no unresolved reference; the supervisor's comments are all answered; the final PDF exists.

## Defense

### [ ] 12.10 Slides (you lead)
- About one slide per minute of the school's time; the story of §24 "The defense"; figures from `report/figures/`.
- **Refs:** §24 "The defense"
- **Done when:** the slides are timed once out loud within the limit; the supervisor has seen them.

### [ ] 12.11 Demo and fallbacks
- A written demo script (what to click, what to say, how long); the cloud demo, the local compose bank and the updated video all ready and tried.
- **Refs:** §24 "The defense", §23 "Cloud", task 8.5
- **Done when:** the demo runs within its time on the cloud and on the laptop; the video plays offline from the laptop; a checklist for the morning of the defense exists.

### [ ] 12.12 Jury questions and mock defenses (you lead)
- A list of at least 40 likely questions with short answers in the user's words; two mock defenses with Claude as the jury, one in the report's language.
- **Refs:** §24 "The defense"
- **Done when:** both mock defenses are done; every question the user struggled with has a better answer written down.

### [ ] 12.13 After the defense
- Cloud VM deallocated (or deleted, with the user's OK); README points to the report and the video; tag `v1.0`.
- **Refs:** §24 "The defense", §23 "Cloud"
- **Done when:** Azure shows no running cost; the tag exists; the README alone lets a reader find the report, the demo video and how to run everything.
