# Index experiment (task 6.6, experiment 3)

**Question:** how much does the statement index `idx_account_time (account_id, created_at)` on
`postings` matter, and in particular its second column?

**Why "its second column" and not "the index":** the index can't simply be removed. The foreign key
`fk_post_account` needs an index that starts with `account_id`, and MySQL refuses to drop the only one
(error 1553). So run B replaces it with an index on `account_id` alone: the account's postings are still
found quickly, but no longer in time order.

**Date:** 2026-12-12, 08:02 → 08:16 UTC. Same conditions as the baseline (`baseline.md`): one laptop,
plugged in, Balanced; same builds, 10% tracing; `statements-read.js`, 200 VUs, 1 min ramp + 3 min +
30 s down (270 s of load); 612,228 postings (611 per demo account on average, ~8,600 on the 5 busiest).
The ledger was publishing last night's outbox backlog in the background during both runs (52,654 and
49,954 events PENDING at their start), as in the baseline's statement run.

## Results

| Run | Index on `postings` | Pages/s | p50 | p95 | p99 | Errors |
|---|---|---|---|---|---|---|
| Baseline (2026-12-11) | `(account_id, created_at)` | 1,549 | 69 ms | 302 ms | 550 ms | 1 request |
| A | `(account_id, created_at)` | **1,559** | **76 ms** | **286 ms** | **501 ms** | 0 |
| B | `(account_id)` only | **919** | **198 ms** | **417 ms** | **777 ms** | 0 |

Run A repeats the baseline within a few percent: the setup is reproducible. Without the second column
(B): **41% fewer pages per second, the median 2.6× slower**. Changing the index took 1–2 s each way
(InnoDB builds it online).

## Why: the query plans (`EXPLAIN ANALYZE`, page 3 = rows 41–60, newest first)

- **With `(account_id, created_at)`**: `Index lookup ... (reverse)`, **60 rows read**, then stop. The
  index already keeps each account's postings in time order, so MySQL walks it backwards from the newest
  and needs no sort. A busy account (8,646 postings) costs the same as a quiet one.
- **With `(account_id)` only**: `Index lookup` of **all** the account's postings (504 for a normal
  account, 8,646 for a busy one), then `Sort: created_at DESC, id DESC`, then keep 20. The work now grows
  with the account's history: every page reads the whole history and sorts it.

So the second column turns "read the whole history and sort it" into "read the 60 rows you show". With
611 postings per account the difference is already 2.6× under load; a real account with years of
history would make it much bigger. (`id` as the tie-breaker needs no column of its own: every InnoDB
secondary index ends with the primary key.)

## Conclusion

Keep `idx_account_time` as it is. A plain index on the foreign key is not enough for a "newest first"
page: the column you sort by belongs in the index, after the column you filter by.

## Also seen (not part of this experiment)

**The count query is the expensive half of a statement page.** For "page X of Y", Spring runs
`select count(posting) ... join posting.entry entry where posting.account.id = ?`. Its plan reads every
posting of the account *and joins each one to `journal_entries`* (170–470 ms for the counts above, measured while the outbox backlog was publishing,
against 20–90 ms for the page itself). The join adds nothing to the count: every posting has exactly
one entry. Counting postings alone, or not counting at all ("next page" instead of "page X of Y"),
would make statements cheaper again. A possible later task.

**Experiment 2 (pool size 10 → 20 → 40) was not run** (decision of 2026-12-11, task 6.6): on one
laptop where k6, five services and MySQL share the CPU, a bigger pool mostly moves the waiting from the
pool to the CPU, and each try would repeat the long transfer runs.
