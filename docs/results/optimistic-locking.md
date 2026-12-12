# Optimistic locking experiment (task 6.7.5, experiment 4)

**Question (DESIGN §14):** optimistic locking with retry instead of `SELECT ... FOR UPDATE`. Better or
worse on the hot accounts?

**Answer: worse, on both scenarios.** Keep pessimistic as the default.

**Date:** 2026-12-12, 10:29 → 10:53 UTC. One laptop, plugged in (checked before each run), Balanced
power plan; 10% tracing; outbox batches of 500 (task 6.9); fraud rules VELOCITY and REPEATED_FAILURES off.
200 VUs, 1 min ramp + 3 min + 30 s down. Each run started with an empty outbox. The four runs ran back to
back, pessimistic first, then the ledger restarted with `TRANSFER_LOCKING=optimistic`.

The numbers are **lower than this morning's** (random pessimistic: 188 answers/s now, 292/s in task 6.9,
same setup). The machine was slower for reasons not measured: a bigger database after two days of
runs, heat, or both. So compare only **inside this table**: each pair ran a few minutes apart.

## Results

Throughput = transfer answers per second of load (count / 270 s), as in the baseline.

| Run | Answers/s | Completed | p50 | p95 | p99 | Max | Retries | 409 ACCOUNT_BUSY | 504 from the gateway |
|---|---|---|---|---|---|---|---|---|---|
| Hot accounts, pessimistic | **120** | 32,475 (100%) | 1.28 s | 3.05 s | 4.14 s | 8.5 s | — | — | 0 |
| Hot accounts, optimistic | **76** (−37%) | 18,820 (91%) | 1.66 s | 5.12 s | **15.7 s** | 21.9 s | 26,273 | **1,835 (8.9%)** | **384** |
| Random, pessimistic | **188** | 47,775 (+ 2,976 INSUFFICIENT_FUNDS) | 798 ms | 1.93 s | 2.65 s | 5.8 s | — | — | 0 |
| Random, optimistic | **162** (−14%) | 41,273 (+ 2,378 INSUFFICIENT_FUNDS) | 884 ms | 2.08 s | 3.24 s | 13.3 s | 803 | 0 | **113** |

Reconciliation after the four runs (on ledger-service directly, 31 s): **OK**, 0 mismatches, 0 unbalanced
entries. No account frozen, outbox empty.

- **Retries:** on the hot accounts, 1.27 retries per request (26,273 for 20,655 requests). On random
  accounts, 1 request in 54 needed one (803 for 43,651).
- **The plain read** in optimistic mode took 1.5 ms on average (`lock.wait{mode=optimistic}`, 91,382 reads
  = 64,306 requests + 27,076 retries, which adds up exactly). Nobody waited *there*: the waiting moved.

## Why optimistic lost

1. **InnoDB locks the row anyway.** "Optimistic" only removes the `FOR UPDATE` at the start. The
   `UPDATE ... WHERE version = ?` still takes the row lock, and on a hot account 40 transfers queue for
   it, just like before. The difference is what happens at the front of the queue: with the lock taken
   first, the next transfer reads the new balance and goes through. With the version check, everyone who
   read the *old* version and queued behind the winner finds the version changed and **starts over**.
   So a hot account makes them wait in the queue *and* redo the work, up to 5 times.
2. **Wasted work.** Every lost try had already read the accounts, checked the freezes and summed the
   daily limit. 26,273 of those were thrown away on the hot accounts, on a laptop whose CPU is the
   bottleneck: fewer transfers completed.
3. **Giving up.** 1,835 transfers (8.9%) lost 5 tries in a row and got 409 ACCOUNT_BUSY. With locks,
   none fail: they just wait.
4. **A new danger: 504 for money that moved.** Queueing up to 5 times took some transfers past the
   gateway's 10 s timeout (p99 15.7 s, max 21.9 s). The ledger finished them (the 20,655 hot requests are
   exactly 18,820 COMPLETED + 1,835 ACCOUNT_BUSY), but the customer got an error: 384 on the hot
   accounts, 113 even on random ones. A retry with the same `Idempotency-Key` would return the stored 201,
   so no money moves twice, but the customer was told "failed" for a payment that went through.
   Pessimistic mode had none.

On random accounts collisions are rare (1 in 54), so the cost is smaller (−14%) but still there. What
optimistic saves, holding the lock a few milliseconds less, is too little to show when the lock was never
the bottleneck.

## Decision

- **The default stays `pessimistic`** (DESIGN §5.2 and §8.5 unchanged). Optimistic stays in the code
  behind `TRANSFER_LOCKING`, tested in both modes (6.7.4), as a documented option, not as something to
  switch on.
- Optimistic locking suits work where collisions are **rare and cheap to retry**, such as editing a
  customer profile. It doesn't suit money moving on accounts many people pay from, where collisions are
  the normal case.
- If optimistic mode were ever used, it would need: fewer tries or a deadline below the gateway timeout,
  so the customer never sees a 504 for completed money.
