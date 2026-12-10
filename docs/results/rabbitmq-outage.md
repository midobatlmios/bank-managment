# RabbitMQ outage (task 4.14)

**Question:** if RabbitMQ goes down while customers keep making transfers, do the events wait
safely and arrive once RabbitMQ is back: every notification, none twice?

**Date:** 2026-12-10. MySQL 8.4.9, RabbitMQ 4.4.1, auth-service, ledger-service and
notification-service from the task 4.13 build, dev profile, on one PC. Times below are UTC.

## What was done

1. Setup, RabbitMQ running: two new customers (Alice, user 7; Bob, user 8), KYC verified, one
   current account each, a new cashier, a 1,000.00 cash deposit to Alice. Then checked the start
   state: every outbox row SENT (ledger 11, auth 14), no transfer notification for Alice or Bob.
2. **19:08:02** RabbitMQ stopped (`rabbitmqctl stop`). Port 5672 closed.
3. **19:08:05 → 19:08:11** 20 transfers of 10.00 from Alice to Bob, straight to ledger-service,
   each with its own `Idempotency-Key`.
4. Looked at the state during the outage.
5. RabbitMQ started again (the broker took about 30 s to boot), then checked everything.

## What happened

**During the outage**
- All 20 transfers answered **201 COMPLETED**. Customers didn't notice anything: the money
  transaction only writes to MySQL (the event goes to the outbox table in the same transaction,
  DESIGN §5.4), so it doesn't need RabbitMQ.
- Balances were right at once: Alice 800.00, Bob 200.00.
- The outbox held **20 `transfer.completed` rows, PENDING, attempts 0**.
- The ledger logged one warning, "RabbitMQ is unreachable, events wait in the outbox", not one
  per second.
- notification-service's listener logged "Restarting Consumer" every few seconds: Spring AMQP keeps
  trying to reconnect by itself.

**After the restart**
- **19:08:58** auth and ledger logged "RabbitMQ is reachable again, publishing continues". All 20
  rows became SENT in that one batch.
- **19:08:59 → 19:09:00** notification-service handled the 20 events and wrote the
  notifications.

## The checks

| Check | Result |
|---|---|
| Outbox rows SENT | **All**: ledger 31 of 31 (the 20 new ones included), auth 14 of 14; none PENDING or FAILED |
| `attempts` of the 20 rows | **0**: the outage used none of the 10 tries |
| Alice: `TRANSFER_SENT` | **20**, one per transfer reference (each of the 20 references checked) |
| Bob: `TRANSFER_RECEIVED` | **20** |
| Events in `processed_events` | **20**, 20 different event ids: each handled once |
| `email_deliveries` for them | 40 rows for 40 notifications: one each, none twice |
| `notification.events.dlq`, `ledger.events.dlq` | **0** messages |

**Done when** (all 20 notifications arrive, none twice, outbox rows all SENT): **true.**

## Why it worked

- **The outbox** (§5.4): the event is a row written in the money transaction. RabbitMQ being down
  can't lose it and can't block the transfer.
- **The publisher checks the connection first**, before it locks any row. With RabbitMQ down it
  stops there, so the rows keep `attempts = 0`. A long outage can't make events "give up" after
  10 tries; only a real refusal from RabbitMQ counts as a try.
- **Durable queue**: `notification.events` was still there after the restart, so nothing published
  into it was lost.
- **None twice** is the idempotent consumer's job (§5.5): `processed_events` has one row per
  event id. This run had no redelivery to block (each event was published once), so it shows
  "nothing lost" more than "duplicates blocked"; duplicates are covered by
  `IdempotentConsumerTest`.

## Something else we saw: emails

Not part of this check, but it showed up. The 40 notifications made 40 emails at once, and the
email job sends up to 50 in a row with no pause. Mailtrap's free sandbox refused most of them:
`550 5.7.0 Too many emails per second`, then `Couldn't connect to host`. Only a few went out on the
first try; the rest waited for their retry (1 min, then 4 min, then FAILED, task 4.11).

The in-app notifications are not affected (they were all there). But a burst of events could turn
emails FAILED just because the mail server limits the rate.

**Fixed the same day** (DESIGN §10): the email job now pauses between two emails (2 s in dev), and a
server problem (can't connect, a `4xx` answer, or "too many") no longer counts as one of the email's
3 tries: the run stops and the job leaves the server alone for 1 minute. Tests:
`EmailDeliveryJobTest` (busy server, pacing) and `SmtpEmailSenderTest` (which failures are the
server's).
