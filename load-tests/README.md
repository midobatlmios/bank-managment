# Load tests (k6)

The four scenarios of DESIGN §14, run through the gateway against the demo data (task 6.3).

| Script | What it measures |
|---|---|
| `transfers-random.js` | Random transfers between the 1,000 demo accounts, ramping up to 200 users. The normal day: little lock contention. |
| `transfers-hot-account.js` | Everyone sends from the same 5 accounts (the 5 demo accounts with the most money, chosen in setup): every transfer waits for the lock on its account (experiment 4). |
| `statements-read.js` | Statement pages 0 to 2 (20 lines each): the statement query and its index (experiment 3). |
| `mixed.js` | 70% statement reads, 30% transfers. |
| `fraud-rules-off.js` | Switches the 2 fraud rules off and leaves them off, for a series of runs (see below). |
| `restore-fraud-rules.js` | Puts the 2 fraud rules back on: after a series, or a run stopped with Ctrl+C. |

## Before a run

1. **k6** (`winget install GrafanaLabs.k6`).
2. **The services** (MySQL, RabbitMQ, all 5 services, Zipkin optional), with:
   - auth-service and ledger-service on the profiles **`dev,demo`**, started from the repository root. The ledger writes `load-tests/data/demo-customers.csv` (git-ignored: the ids come from your database).
   - the gateway with **`RATE_LIMIT_LOGIN=100000`**. Its normal 20 logins a minute per address would refuse the test's logins (all from one address).
   - for real measurements (6.5 and later): **`TRACING_SAMPLING_PROBABILITY=0.1`** on every service. Tracing every request costs time too.
3. **Environment variables** in the shell that runs k6 (never in a file):
   - `DEMO_PASSWORD`: the demo customers' password.
   - `ADMIN_PASSWORD`: admin@bank.local's password.

## Running

```powershell
k6 run load-tests/transfers-random.js                  # the full run: 1 min ramp to 200 users, 3 min, 30 s down
$env:PROFILE = 'smoke'; k6 run load-tests/mixed.js     # 1 minute, at most 20 users: "does the script work?"
$env:VUS = '50'; k6 run load-tests/transfers-hot-account.js
```

After each run, start the reconciliation (`POST /api/admin/reconciliation/run` as admin, 202), read `GET /api/admin/reconciliation/runs/{id}` until it is no longer RUNNING, and write the result down (§14). Since task 6.11 this works through the gateway.

### A series of runs (a baseline, an experiment)

Every transfer writes an event to the ledger's outbox, which publishes them in batches. Until task 6.9 the outbox fell behind under load (a slow batch query and batches of 100: 66,825 events waiting after one run); since then (new index, batches of 500) it keeps up, with **a few thousand events still waiting when k6 stops**, gone within seconds. The rules below still hold, and matter again if you test with `OUTBOX_BATCH_SIZE=100`:

1. **The fraud rules must stay off until the outbox is empty.** fraud-service checks every completed transfer again when its event arrives. In 6.5 a run's teardown switched VELOCITY back on while the backlog was still arriving: 5,085 alerts, 316 of them CRITICAL, froze 60 demo accounts, and the next run measured nothing but ACCOUNT_FROZEN.
2. **Each run should start with an empty outbox.** In the baseline (6.5) emptying it took 10–20 minutes, so only the first run waited; since 6.9 it takes seconds, so wait for it before every run.

So, for a series: `k6 run fraud-rules-off.js` once; then for each scenario (transfers-random, transfers-hot-account, statements-read, mixed) wait until `SELECT COUNT(*) FROM outbox_events WHERE status='PENDING'` in ledger_db is 0, run it, run a reconciliation; at the end wait for 0 again **and** for RabbitMQ's `fraud.events` queue to be empty (management page http://127.0.0.1:15672, or `GET /api/queues/%2F/fraud.events`: `messages_ready` + `messages_unacknowledged` = 0), then `k6 run restore-fraud-rules.js`. "One more minute" is not enough: in task 6.7.5 the queue still held ~6,000 events when the outbox was already empty. The reconciliation takes over 10 s once the ledger is big: call ledger-service directly (`http://127.0.0.1:8082/api/admin/reconciliation/run`, admin token), not through the gateway. (The scenarios' own setup finds the rules already off, so their teardown leaves them off.)

## What the scripts do, and why

- **Fraud rules VELOCITY and REPEATED_FAILURES are off during a run.** VELOCITY (more than 5 transfers per account in 10 minutes) would put almost every test transfer on hold, and REPEATED_FAILURES could then freeze the accounts: the tests would measure holds, not payments. `setup()` switches off those of the two that are on; `teardown()` switches back on exactly those. The fraud pre-check still runs for every transfer, so its time is in the numbers. Stopped with Ctrl+C? Run `restore-fraud-rules.js`.
- **`setup()` logs all 1,000 users in before the measured part**, 10 at a time, and the VUs reuse the tokens (a user logs in again only if the run is longer than 8 minutes; tokens last 10). A login checks the password with BCrypt inside a database transaction, so auth-service runs at most 10 at once (its pool size): about **8 logins a second** on this PC. When the 200 VUs logged in themselves during the ramp, 188 waited for a connection and got 503s (task 6.5). Setup takes about 2 minutes per run because of that.
- **A failed login waits 1 s before the next try**, so a slow auth-service doesn't turn into a login storm.
- **Each VU sends from its own 5 customers in turn** (VU 1: customers 1, 201, 401...), so all 1,000 accounts send.
- **422 is an answer, not a failure.** A refused transfer (e.g. not enough money) is a correct answer of the bank; `http_req_failed` counts only real problems (5xx, timeouts, 401). The `transfer_outcomes` counter has every answer, tagged by HTTP status. The thresholds fail a run with failed checks, over 1% real errors, no iterations at all (a script stuck in a loop), or fewer than 95% of transfers taken (`transfers_accepted`: 201 or 202). That last one exists because a run "passed" with every transfer refused (ACCOUNT_FROZEN).
- **Times per request type**: `http_req_duration{name:transfer}` and `{name:statement}` in the summary (mixed.js mixes them), with p99.
- **Amounts**: 1 to 50 for normal transfers, 0.01 to 0.10 from the hot accounts, so they still have money after many runs. The demo accounts have a 1,000,000.00 daily limit (the product's 5,000.00 would refuse most transfers after the first minute).
