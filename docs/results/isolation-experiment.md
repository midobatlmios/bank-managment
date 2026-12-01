# Isolation experiment (task 2.6)

**Question:** DESIGN §5.2 says the money transaction must be READ COMMITTED and must lock the
accounts with its first statement. What actually breaks if we use MySQL's default,
REPEATABLE READ, and read something before the lock?

**Date:** 2026-11-30. MySQL 8.4.9, Spring Boot 4, Hibernate, HikariCP pool of 10.

## Setup

Concurrency test 4 (`TransferConcurrencyTest.dailyLimitRaceLetsExactlyTenThrough`):
an account with 5,000.00 and a daily limit of 1,000.00; 20 transfers of 100.00 start at the
same moment. Correct result: exactly 10 COMPLETED and 10 DAILY_LIMIT_EXCEEDED.

`TransferTransactionService.complete()` was changed temporarily, then put back:

| Variant | Isolation of `complete()` | Plain read before the lock |
|---|---|---|
| A | REPEATABLE READ | yes: `sumUsedToday(...)` (today's transfers) |
| B | REPEATABLE READ | no |
| C | READ COMMITTED (the real code) | yes |
| Real code | READ COMMITTED | no |

Each variant ran the test 10 times.

## Results

| Variant | Runs passed | What happened |
|---|---|---|
| A | **0 / 10** | Every run: only 2 or 3 transfers completed, the other 17 or 18 crashed with `ObjectOptimisticLockingFailureException` on `update ledger_accounts ... where id=? and version=?` |
| B | 9 / 10, then 10 / 10 | One run hung (10 tasks waiting on MySQL past the 60 s timeout, while the whole machine was slow). A rerun passed 10 / 10 in 40 s, so this was very likely the environment, not the isolation level |
| C | 10 / 10 | Correct: 10 COMPLETED, 10 DAILY_LIMIT_EXCEEDED |
| Real code | 10 / 10 | Correct |

## Why variant A fails

I expected "more than 10 complete": the daily-limit sum is read from an old snapshot, so it
misses transfers that committed while we were waiting for the lock. That *is* wrong in
variant A. But something else breaks first, and it is more dangerous.

1. Under REPEATABLE READ, the **first plain read** of a transaction freezes a snapshot. In
   variant A that read happens *before* the lock, while the other 19 transfers are all still
   running, so the snapshot holds the account's old balance and old `version`.
2. The `SELECT ... FOR UPDATE` that follows is a *locking* read. Locking reads ignore the
   snapshot and return the latest committed row. So far so good.
3. Then the code calls `entityManager.refresh(account, PESSIMISTIC_WRITE)` (§5.2 "no stale
   entities"). The SQL log showed this refresh is a **plain** `SELECT ... where id=?`, with no
   `FOR UPDATE`, because Hibernate knows the row is already locked. A plain read uses the
   snapshot, so the entity now holds the **old** balance and the **old** version again.
4. The posting writes `balance = old balance − 100` with `where version = old version`.
   The real row has a newer version, so 0 rows match and Hibernate throws.

Only the transfers whose snapshot happened to be taken after the previous commit got
through: 2 or 3 per run.

**What saved us is `@Version`.** Without it, step 4 would have written
"old balance − 100" over the real balance. That is a *lost update*: the debits of the
transfers that committed in between would disappear, and money would be created. The
optimistic version check turned a silent money bug into a loud error.

## Why the other variants work

- **B (REPEATABLE READ, no early read):** the first plain read now happens *after* the lock,
  so the snapshot is taken while we hold the lock and it already contains every earlier
  commit. It works, but only by accident: one innocent read added before the lock (a log
  line, a check, a lazy-loaded field) silently turns it into variant A.
- **C (READ COMMITTED, early read):** under READ COMMITTED every plain read sees the latest
  committed data. The early read is harmless: the refresh and the daily-limit sum after the
  lock see everything that committed before we got the lock.

## Lessons

1. **READ COMMITTED is what makes the code safe**, not the luck of having no read before the
   lock. That's why `complete()` sets it explicitly (and why it must be set on the method
   that *starts* the transaction: PostingService joins it and its own setting is ignored).
2. Under REPEATABLE READ, **a locked row and a plain read of the same row can disagree** in
   the same transaction. Hibernate mixes both kinds of reads without telling you.
3. `@Version` on accounts is a cheap safety net. It doesn't make the code right, but it turns
   a lost update into an exception.
4. Keep the lock as the first statement anyway (§5.2): it costs nothing and removes a whole
   class of surprises.

After the experiment, `complete()` was restored to READ COMMITTED with the lock first
(checked: the file is byte-for-byte the original), and test 4 passes 10 runs in a row.
