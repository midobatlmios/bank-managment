# Baseline (task 6.5, experiment 1)

**Question:** how fast is the bank as it is now (pessimistic locking, HikariCP pool 10 per service), so
the later experiments (§14: pool size, index, optimistic locking, virtual threads, outbox batch) have
numbers to compare against?

**Date:** 2026-12-11, 21:59 → 22:34 UTC.

## Test conditions

- **One laptop for everything**: Intel Core Ultra 7 255U (12 cores / 14 threads, a 15 W chip), 32 GB
  RAM, Windows 11, **plugged in**, power plan Balanced. k6, the 5 services, MySQL 8.4.9, RabbitMQ and
  Zipkin all share it. In a real bank each runs on its own machine, so the absolute numbers are low;
  what matters is comparing experiments run the same way.
- Builds of tasks 6.1–6.4, Java 17 (Temurin 17.0.21). auth and ledger on profiles `dev,demo`; gateway
  with `RATE_LIMIT_LOGIN=100000`; every service with `TRACING_SAMPLING_PROBABILITY=0.1`.
- Data: the 1,000 demo customers (task 6.3), 10,000.00 each at the start of the day, daily limit
  1,000,000.00. The database already held about 100,000 transfers from earlier runs that day; at the end
  of this baseline: about 380,000 transfers, 304,000 journal entries, 610,000 postings, 370,000 outbox rows.
- k6 v2.4.0, `load-tests/` as of this task. Each scenario: `setup()` logs the 1,000 users in first
  (~60–70 s, not measured), then **1 min ramp to 200 VUs, 3 min at 200, 30 s down** (270 s of load).
- Fraud rules VELOCITY and REPEATED_FAILURES off for the whole series (`load-tests/README.md`).
- **Order**: random started with an empty outbox. The other three ran back to back, each starting with
  the previous runs' outbox backlog still being published (50,724, 82,691 and 79,091 events PENDING).
  Running the next experiments the same way keeps them comparable.

## Results

Throughput = requests / 270 s of load (ramps included, setup not). Times are k6's, measured at the
client through the gateway, for the request type in question.

| Run | Scenario | VUs | Throughput (req/s) | p50 | p95 | p99 | Errors | Reconciliation |
|---|---|---|---|---|---|---|---|---|
| 1 | random | 200 | 297 transfers/s (80,275) | 486 ms | 1.21 s | 1.68 s | 0 (2.0% refused: not enough money) | OK |
| 1 | hot account | 200 | 151 transfers/s (40,667) | 1.08 s | 2.29 s | 3.50 s | 0 (0 refused) | OK ¹ |
| 1 | statements | 200 | 1,549 pages/s (418,264) | 69 ms | 302 ms | 550 ms | 1 request (max 27.5 s) | OK |
| 1 | mixed: transfers | 200 | 104 transfers/s (28,063) | 729 ms | 1.58 s | 3.20 s | 0 (2.8% refused: not enough money) | OK ¹ |
| 1 | mixed: statements | 200 | 243 pages/s (65,538) | 313 ms | 718 ms | 1.35 s | 1 request | OK ¹ |

¹ Through the gateway the reconciliation answered 504 after these runs: it took **21 s**, over the
gateway's 10 s timeout. Run directly on ledger-service at the end: **OK**, 0 balance mismatches,
0 unbalanced entries, trial balance 20,093,000.00 = 20,093,000.00. No account was frozen after the series.

"Refused: not enough money" is a 422 INSUFFICIENT_FUNDS, a correct answer: after a day of random
transfers some demo accounts are near their overdraft limit. The hot-account scenario sends from the
5 accounts with the most money (chosen in setup), so it had none.

## What the numbers say

- **Transfers: ~300/s with little contention, half that on hot accounts.** On 5 hot accounts every
  transfer waits for the row lock (`SELECT ... FOR UPDATE`) of the one before: throughput halves and
  p95 doubles. That's the number experiment 4 (optimistic locking) has to beat.
- **Statements are ~5× faster than transfers** (one indexed query, no lock, no event, no fraud call).
  Experiment 3 (removing `idx_account_time`) will show how much of that is the index.
- **Mixed: reads slow down when writes run beside them** (statement p50 69 ms alone, 313 ms in mixed):
  they share the CPU, the connection pool and MySQL.

## Findings (things the baseline found, beyond the numbers)

1. **The outbox can't keep up with the bank.** The publisher sends batches of 100 then waits 1 s
   (`OutboxPublisher.BATCH_SIZE`, `fixedDelay = 1 s`): at most ~100 events/s, and **40–67 events/s
   measured**. The bank makes ~300 transfers/s, so under load the backlog only grows: 101,454 events
   PENDING when the series ended, about 30–40 minutes of publishing. No money is at risk (the outbox
   only delays), but notifications and fraud's after-transfer checks arrive late. → Experiment 6
   (batch 100 → 500), and maybe a shorter delay when a batch was full.
   **Fixed in task 6.9** (`outbox-experiment.md`): the real cause was the batch query reading the whole
   table (357,098 rows, 4 s per batch); new index `(status, id)` and batches of 500 in the ledger: the
   outbox now keeps up, lag ~6 s.
2. **auth-service does ~8–17 logins/s**, because a login checks BCrypt (~0.25 s) *inside* a transaction
   and so holds one of the 10 DB connections the whole time. When 200 VUs logged in at once, 188 waited
   for a connection and got 503s. Possible fix (a later task, not done here): check the password before
   opening the transaction, and keep the row lock only for the counter update.
   **Fixed in task 6.10** (2026-12-12, DESIGN §6.4): BCrypt now runs with no transaction open. Measured
   through the gateway, plugged in, nothing else running, 50 users logging in again and again for 60 s:
   **28.1 → 30.8 logins/s** (p50 1.62 → 1.56 s), 0 errors both times. Only +10%: alone, the real limit
   is the **CPU**. BCrypt at strength 12 is slow on purpose, and ~30 checks a second is what this
   laptop's cores can do. A burst of 200 users still fails 26% of the time, but now as **504** (they
   wait more than the gateway's 10 s in line for the CPU), with **0** "connection not available" in
   auth's log. So the fix removed the pool starvation, where waiting logins held the connections every
   other auth request needed, not the BCrypt cost. Going further means more CPU (more auth instances),
   or turning away a login burst quickly with 429 instead of queueing it; not lowering BCrypt's strength.
3. **Fraud re-checks arrive after the run.** fraud-service checks every completed transfer again when
   its event arrives. With the backlog, that is minutes after k6 stopped: when a run's teardown switched
   VELOCITY back on too early, 5,085 alerts (316 CRITICAL) froze 60 demo accounts. The load-test
   procedure now keeps the rules off until the outbox is empty; the 316 freezes were released by the
   admin (audited).
4. **Reconciliation takes 21 s at this size** and goes through the gateway's 10 s request timeout. A
   report job that grows with the data should not be a synchronous request: start it and fetch the
   result later, or run it only on the scheduler (later task).
   **Fixed in task 6.11** (2026-12-12, DESIGN §8.7): the POST answers **202** with the RUNNING run and the
   checks run in the background; `GET /api/admin/reconciliation/runs/{id}` gives the result. Through the
   gateway: 202 in 0.4 s, a second POST got the same run, OK after 21 s.
5. **Battery halves everything.** The same random run on battery (earlier that evening): 86
   transfers/s, p95 3.94 s, 6.6 logins/s. Plugged in: 297/s, p95 1.21 s, 15.8 logins/s. Every
   experiment must run plugged in, or its numbers mean nothing.

## How to repeat it

`load-tests/README.md`, "A series of runs". The raw k6 summaries (`--summary-export`) stayed on the PC that ran
them; the numbers above are copied from them.
