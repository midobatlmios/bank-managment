# Load tests (k6)

The four scenarios of DESIGN §14, run through the gateway against the demo data (task 6.3).

| Script | What it measures |
|---|---|
| `transfers-random.js` | Random transfers between the 1,000 demo accounts, ramping up to 200 users. The normal day: little lock contention. |
| `transfers-hot-account.js` | Everyone sends from the same 5 accounts: every transfer waits for the lock on its account (experiment 4). |
| `statements-read.js` | Statement pages 0 to 2 (20 lines each): the statement query and its index (experiment 3). |
| `mixed.js` | 70% statement reads, 30% transfers. |
| `restore-fraud-rules.js` | Puts the 2 fraud rules back on after a run stopped with Ctrl+C. |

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

After each run, run the reconciliation (`POST /api/admin/reconciliation/run` as admin) and write the result down (§14).

## What the scripts do, and why

- **Fraud rules VELOCITY and REPEATED_FAILURES are off during a run.** VELOCITY (more than 5 transfers per account in 10 minutes) would put almost every test transfer on hold, and REPEATED_FAILURES could then freeze the accounts: the tests would measure holds, not payments. `setup()` switches off those of the two that are on; `teardown()` switches back on exactly those. The fraud pre-check still runs for every transfer, so its time is in the numbers. Stopped with Ctrl+C? Run `restore-fraud-rules.js`.
- **Each user logs in once, then again after 8 minutes** (tokens last 10). A login is a BCrypt check, about 0.25 s of CPU on auth-service: logging in per request would measure BCrypt. In the full runs, the first minute (the ramp) includes the 1,000 logins: compare the steady part.
- **Each VU sends from its own 5 customers in turn** (VU 1: customers 1, 201, 401...), so all 1,000 accounts send.
- **422 is an answer, not a failure.** A refused transfer (e.g. not enough money) is a correct answer of the bank; `http_req_failed` counts only real problems (5xx, timeouts, 401). The `transfer_outcomes` counter has every answer, tagged by HTTP status. The thresholds fail a run with failed checks, over 1% real errors, or no iterations at all (a script stuck in a loop).
- **Amounts**: 1 to 50 for normal transfers, 0.01 to 0.10 from the hot accounts, so they still have money after many runs. The demo accounts have a 1,000,000.00 daily limit (the product's 5,000.00 would refuse most transfers after the first minute).
