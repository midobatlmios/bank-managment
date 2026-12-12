# Experiments: summary

One page for all the measurements of this project. Details and raw numbers are in each file.
Load tests: one laptop (Core Ultra 7 255U, plugged in) runs k6, the five services, MySQL and RabbitMQ;
compare the numbers with each other, not with a real bank's.

## The §14 experiments (Phase 6)

| # | Experiment | Result | Decision | File |
|---|---|---|---|---|
| 1 | **Baseline** (pessimistic locking, pool 10) | Random transfers 297/s (p95 1.21 s); hot account 151/s (p95 2.29 s); statements 1,549 pages/s (p95 302 ms); reconciliation OK | The reference for the others | `baseline.md` |
| 2 | HikariCP pool 10 → 20 → 40 | Not run | One laptop shares its CPU between everything: a bigger pool mostly moves the queue from the pool to the CPU | — |
| 3 | **Statement index** `(account_id, created_at)` vs `(account_id)` | 1,559 vs 919 pages/s; p50 76 vs 198 ms. Without the time column MySQL reads and sorts the whole history for every page | Keep the composite index | `index-experiment.md` |
| 4 | **Optimistic locking + retry** (setting `TRANSFER_LOCKING`) | Hot accounts: 76 vs 120 answers/s (−37%), p99 15.7 vs 4.1 s, 8.9% gave up (409), 384 504s for transfers that did complete. Random: −14%, 113 504s. Reconciliation OK | Keep pessimistic as the default; optimistic stays as a tested option | `optimistic-locking.md` |
| 5 | Java 21 + virtual threads | Dropped from Phase 6 | Belongs with a real Java 21 upgrade | — |
| 6 | **Outbox**: batch query, then batch 100 → 500 | Batch query read the whole table (357,098 rows, 4 s) → new index `(status, id)`: 100 rows, 2 ms. Then at batch 100: 66,825 events behind, lag p50 172 s; at 500: 1,538 behind, lag p50 5.5 s | Index `(status, id)` + `FORCE INDEX`; ledger batches of 500 | `outbox-experiment.md` |

## Earlier checks

| Task | Question | Result | File |
|---|---|---|---|
| 2.6 | What breaks if the money transaction uses MySQL's default REPEATABLE READ, or reads before it locks? | REPEATABLE READ with a read before the lock: 0 of 10 runs correct (17–18 of 20 parallel transfers crashed on an optimistic-lock error). READ COMMITTED, the real code: 10 of 10 | `isolation-experiment.md` |
| 4.14 | Does an outage of RabbitMQ lose or duplicate events? | No: transfers kept working (the outbox only writes to MySQL), every event arrived once after the restart. Found: a burst of emails was refused by Mailtrap → email pacing | `rabbitmq-outage.md` |

## What the measurements taught (the short version)

1. **An index serves a query only in its column order.** A range or a missing column in the middle
   breaks the sort order, and MySQL then reads far more rows than it returns (experiments 3 and 6).
   Read `EXPLAIN ANALYZE`: it shows the rows actually read.
2. **Slow work that grows with the data hides until the data is big.** The outbox query was fine on a
   fresh database and took 4 s after two days of load tests (and SENT rows are kept 7 days anyway).
3. **A background publisher must be faster than the business.** At batch 100 the outbox fell minutes
   behind; notifications and fraud's after-transfer checks arrived late, and fraud rules switched back
   on too early then froze 60 accounts (baseline, finding 3).
4. **Locks queue the work, they don't break it.** On 5 hot accounts throughput halved and p95 doubled,
   with no errors and reconciliation OK (baseline). Optimistic locking was worse there: InnoDB locks the
   row at the `UPDATE` anyway, so transfers still queue, and then the losers redo their work (experiment 4).
5. **A test that "passes" can measure the wrong thing.** Runs passed while every transfer was refused
   (daily limit, frozen accounts) or while a script looped: the load tests now fail when under 95% of
   transfers are taken or nothing ran.
6. **The machine is part of the measurement.** On battery everything ran at about half speed.

## Fixed after the measurements

- Login checked BCrypt inside a database transaction (`baseline.md`, finding 2): fixed in task 6.10.
  28.1 → 30.8 logins/s; the pool no longer runs dry, and the CPU (BCrypt, slow on purpose) is now the limit.
- Reconciliation (~20 s) passed through the gateway's 10 s timeout (`baseline.md`, finding 4): fixed in
  task 6.11. It now starts in the background (202) and the result is read by id.

## Still open (found, not tasks yet)

- `GET /api/admin/stats` takes ~12 s on the dev data (millions of rows from the load tests, laptop on battery), past the gateway's 10 s timeout, so through the gateway it answers 503. Found while testing task 6.12.
- The statement count query joins `journal_entries` for nothing (`index-experiment.md`).
