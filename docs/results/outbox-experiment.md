# Outbox experiment (task 6.9, experiment 6)

**Question (DESIGN §14):** what does the outbox batch size (100 → 500) do to the publish lag?

**What we found first:** the batch size wasn't the main problem. The publisher's batch query read the
whole table, so it got slower as the table grew. That was fixed first (a new index), then the batch size
was measured.

**Date:** 2026-12-12, 08:30 → 08:57 UTC. Same conditions as the baseline (`baseline.md`): one laptop,
plugged in, Balanced; 10% tracing; `transfers-random.js`, 200 VUs, 1 min ramp + 3 min + 30 s down;
fraud rules VELOCITY and REPEATED_FAILURES off. ledger_db `outbox_events` held about 370,000 rows,
nearly all SENT (no cleanup ran yet: SENT rows are kept 7 days). Each run started with an empty outbox.

## 1. The batch query read the whole table

The query (DESIGN §5.4):

```sql
SELECT ... FROM outbox_events
WHERE status = 'PENDING' AND next_attempt_at <= now
ORDER BY id LIMIT 100 FOR UPDATE SKIP LOCKED
```

The index was `(status, next_attempt_at, id)`. It finds the PENDING rows, but sorted by
`next_attempt_at`, not by `id`: the range on the middle column breaks the `id` order (the same lesson
as the statement index in `index-experiment.md`). To avoid a sort, MySQL walked the table in
primary-key order from its very first row and checked each one. The PENDING rows are the newest, at
the end, so **every batch read all the old SENT rows first**:

| | Before | After: index `(status, id)` |
|---|---|---|
| Rows read for one batch of 100 (`EXPLAIN ANALYZE`, dev database) | **357,098** | **100** |
| Time of the batch query | **4,051 ms** | **2.1 ms** |
| Drain speed, batch 100, no load | **20 events/s** (this morning; 40–67/s the day before, with a smaller table) | **92 events/s** |

The new index lets MySQL jump to the first PENDING row and read in `id` order. The migration is
`V10` (ledger), `V5` (auth), `V7` (fraud); it took 1.5 s on the ledger's 369,000 rows.

**`FORCE INDEX`:** the ledger also has `idx_outbox_sent (status, sent_at)` for the cleanup job. MySQL
rated the two indexes the same and, in the test, picked that one: it then reads **every** PENDING row and
sorts them to keep 100 (all 1,000 of the test's backlog; ~50,000 of a real one). Only `(status, id)`
can stop after one batch, so the query names it. `OutboxPublisherTest` checks the plan: with a
backlog of 1,000 behind 5,000 SENT rows, it uses `idx_outbox_pending`, reads 100 rows, no sort.

## 2. Batch size 100 vs 500 (new index)

| | Batch 100 | Batch 500 |
|---|---|---|
| Transfers in the run | 87,206 (323/s) | 78,855 (292/s) |
| Transfer p50 / p95 / p99 | 426 ms / 1.18 s / 1.81 s | 453 ms / 1.30 s / 2.37 s |
| Events published per second (backlog, no load) | 93 | **408** |
| **Events still waiting when the run ended** | **66,825** | **1,538** (gone in 5 s) |
| **Publish lag** p50 / p95 / p99 (event written → RabbitMQ confirmed) | **172 s / 189 s / 189 s** | **5.5 s / 6.3 s / 6.6 s** |
| Errors | 0 | 0 |

Reconciliation after both runs (on ledger-service directly, it takes 18 s): **OK**, 0 mismatches,
0 unbalanced entries. 159,900 transfers COMPLETED, 6,161 refused for not enough money (accounts near
their overdraft after two days of random transfers), no account frozen.

- **At 100 the outbox can't keep up.** One run every second sends at most 100 events: ~93/s measured.
  The bank makes ~300 transfers/s, so the backlog grows by ~200 events every second, and by the end of
  the run notifications and fraud's after-transfer checks were **3 minutes late**.
- **At 500 it keeps up.** It can send ~400/s, more than the bank makes; the lag stays around
  **6 seconds** (mostly the wait between runs plus the time the batch takes).
- **The cost:** a little less transfer throughput (292 vs 323/s, p99 2.4 s vs 1.8 s): the publisher now
  does its work *during* the load instead of after it, on the same laptop and the same MySQL. Each batch
  also keeps its rows locked longer (until RabbitMQ has confirmed 500 messages), but no transfer waits
  for those rows: transfers only insert new ones.

(The metric's *mean* lag is not used: it includes last night's leftover events, written ~12 hours
earlier.)

## Conclusion

- **The index was the real bug**: keep `(status, id)` with `FORCE INDEX`. Without it the outbox gets
  slower every day the table grows, whatever the batch size.
- **ledger-service uses batches of 500** (`banking.outbox.batch-size`, `OUTBOX_BATCH_SIZE`).
  auth and fraud keep the default 100: they write a few events a minute.
- Not tried: running the next batch at once when a batch was full (instead of waiting 1 s). With 500
  per batch it isn't needed at this load.
