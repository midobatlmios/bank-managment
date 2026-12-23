# BPMN diagrams (task 9.11)

Three of the bank's real workflows, drawn in BPMN 2.0 (DESIGN §21 "Workflows (BPM)").
Each one is saved twice: `<name>.bpmn` (the source, opens in any BPMN tool) and `<name>.png` (for the report).

| File | Workflow | DESIGN |
|---|---|---|
| `kyc-review.bpmn` / `.png` | KYC review | §7 |
| `cash-four-eyes.bpmn` / `.png` | Cash operation with four-eyes approval | §8.3, §8.4 "Cash desk" |
| `fraud-alert-review.bpmn` / `.png` | Fraud alert review | §9, §8.5 "Held transfers" |

**The rule:** every task, gateway and end event below is something the API really does (checked in the code
on 2026-12-19). Don't add steps the bank doesn't do. Physical actions with no API call (handing cash over)
may be drawn only as a **manual task** (hand icon), so the reader sees it is not software.

**Tools (free):** Camunda Modeler (desktop, exports PNG) or https://demo.bpmn.io (browser, nothing to install;
it saves `.bpmn` and `.svg`, so turn the SVG into a PNG afterwards).

**BPMN reminders**
- Solid arrow = sequence flow (the next step). Dotted arrow = data association (a document or a database row).
- Exclusive gateway (◇ with ✕) = one path is chosen. Event-based gateway = whichever event comes first wins
  (used for "approved" against "24 h timer").
- Every path ends in an end event named after the final status (`COMPLETED`, `REJECTED`, ...).
- A message (envelope) = an event sent through RabbitMQ (e.g. `cash.approval-requested`) or a notification.

---

## 1. KYC review (`kyc-review`)

**Lanes:** Customer · Bank system (auth-service + notification-service) · Employee

| # | Lane | Element | What really happens (API) |
|---|---|---|---|
| 1 | Customer | Start event "wants to open an account" | |
| 2 | Customer | Task **Sign up** | `POST /auth/signup` |
| 3 | System | Task **Create customer, KYC = PENDING** | publishes `user.registered` (data: `users` row) |
| 4 | System | Message **Notify every employee** | notification `KYC_TO_REVIEW` → `/back-office/customers/{userId}` |
| 5 | Employee | Task **Open the KYC queue** | `POST /api/users/search` with `kycStatus = PENDING`, oldest first |
| 6 | Employee | Task **Review the customer** | `GET /api/users/{id}` |
| 7 | Employee | Gateway **Identity OK?** | |
| 8a | Employee | Yes → Task **Verify** | `PUT /api/users/{id}/kyc` `VERIFIED` (the UI asks to confirm: it is final) |
| 8b | Employee | No → Task **Reject with a reason** | `PUT /api/users/{id}/kyc` `REJECTED` + note (note required, else 400) |
| 9 | System | Task **Save decision + audit log** | `kyc_status`, `kyc_reviewed_by/at`, `audit_log`, publishes `user.kyc-changed` |
| 10 | System | Message **Notify the customer** | notification `KYC_UPDATED` → `/profile` (the note is shown only on a rejection) |
| 11a | | End event **VERIFIED** | the ledger now lets an employee open accounts for this customer (`POST /api/accounts/for-user/{userId}`) |
| 11b | | End event **REJECTED** | |

Optional details (true, draw them if they fit):
- A rejected customer can be **verified later**: an employee finds them with Customer search and reviews again
  (arrow from REJECTED back to step 6). A verified customer can't be changed: a new decision is `409 INVALID_STATE`.
- Two employees deciding at once: the second gets `409` (a colleague decided first).
- Not in the bank (don't draw): document upload, email verification (DESIGN §20, stretch goals).

---

## 2. Cash operation with four-eyes approval (`cash-four-eyes`)

**Lanes:** Customer (at the counter) · Teller (employee A, the requester) · Checker (employee B or an admin) · Ledger system

| # | Lane | Element | What really happens (API) |
|---|---|---|---|
| 1 | Customer | Start event "at the cash desk" | |
| 2 | Teller | Task **Enter deposit or withdrawal** | `POST /api/cash/deposits` or `/withdrawals`, header `Idempotency-Key`; amount > 0, ≤ 1,000,000, 2 decimals (else 400, nothing saved) |
| 3 | System | Gateway **Amount ≥ 50,000?** | |
| **Small amount** | | | |
| 4 | System | Task **Post the entry** | `PostingService`: vault ↔ customer account |
| 5 | System | Gateway **Posted?** | |
| 6a | System | Yes → **COMPLETED** | publishes `cash.completed` → customer notified `CASH_COMPLETED`; answer 201 |
| 6b | System | No → **FAILED** | `INSUFFICIENT_FUNDS`, `ACCOUNT_FROZEN` or `ACCOUNT_CLOSED`; row saved FAILED, answer 422 |
| **Big amount (four-eyes)** | | | |
| 7 | System | Task **Save as PENDING_APPROVAL** | no money moves; publishes `cash.approval-requested` |
| 8 | System | Message **Notify the other employees** | notification `CASH_APPROVAL_NEEDED` to every employee **except the requester** |
| 9 | System | Event-based gateway | whichever comes first: the checker's decision, or the 24 h timer |
| 10 | System | Timer **24 h** → End **EXPIRED** | cash approval expiry job (every 5 min); no money ever moved, no event |
| 11 | Checker | Task **Review pending operations** | `GET /api/cash/operations?status=PENDING_APPROVAL` |
| 12 | Checker | Gateway **Approve?** | |
| 13a | Checker | No → Task **Reject** → End **REJECTED** | `POST /api/cash/operations/{id}/reject`; audit log, no money moves |
| 13b | Checker | Yes → Task **Approve** | `POST /api/cash/operations/{id}/approve` |
| 14 | System | Task **Post the entry** → Gateway **Posted?** | same as 4–5: **COMPLETED** (`cash.completed`) or **FAILED** (funds, frozen, closed) |

What makes it "four-eyes" (show it clearly, e.g. with a text annotation):
- The checker must be a **different person**: the requester gets `403 FORBIDDEN` on their own operation.
- Approve or reject after 24 h is refused (`409 INVALID_STATE`) even if the job has not run yet.
- The account is checked at **approval**, not at creation: an account frozen during the wait makes the approval FAILED.

Manual tasks (optional, hand icon): customer hands over cash (deposit) before step 2; teller gives cash
(withdrawal) only after COMPLETED.

---

## 3. Fraud alert review (`fraud-alert-review`)

**Lanes:** Customer · Ledger service · Fraud service · Staff (employee; assigning is admin only)

| # | Lane | Element | What really happens (API) |
|---|---|---|---|
| 1 | Customer | Start event "sends a transfer" | `POST /api/transfers` |
| 2 | Ledger | Task **Ask the fraud pre-check** | `POST /internal/fraud/check` (800 ms timeout, no retry) |
| 3 | Fraud | Task **Run the rules, score 0–100** | 5 rules, score = sum of weights; saves `check_requests` |
| 4 | Fraud | Gateway **Decision?** | |
| 5a | Fraud → Ledger | ALLOW (< 50) → transfer posted → End **COMPLETED**, no alert | (draw short: not the subject) |
| 5b | Fraud | REVIEW (50–79) → Task **Create alert MEDIUM/HIGH, OPEN** | Ledger saves transfer `ON_HOLD (FRAUD_REVIEW)`, 202, `transfer.held` → customer notified |
| 5c | Fraud | BLOCK (≥ 80) → Task **Create alert CRITICAL, OPEN** | publishes `fraud.alert.raised` → Ledger adds a **FRAUD freeze**; transfer `REJECTED`, 422 |
| 6 | Customer | Task (optional) **Answer the alert** | `PUT /api/fraud/alerts/{id}/customer-response`, **once** |
| 7 | Fraud | Gateway **Customer's answer?** | `CONFIRMED_BY_CUSTOMER` → nothing changes. `DENIED_BY_CUSTOMER` → alert becomes CRITICAL, `fraud.alert.raised` (if not CRITICAL already) → FRAUD freeze |
| 8 | Staff | Task (optional, admin) **Assign the alert** | `PUT /api/fraud/alerts/{id}/assign` → `INVESTIGATING`, `fraud.alert.assigned` → assignee notified |
| 9 | Staff | Task **Review the alert** | `GET /api/fraud/alerts?status=OPEN`, `GET /api/fraud/alerts/{id}` |
| 10 | Staff | Gateway **Real fraud?** | `PUT /api/fraud/alerts/{id}/resolve` with notes (required); publishes `fraud.alert.resolved` |
| 11a | Ledger | No (FALSE_POSITIVE) → Task **Release this alert's freeze, run the held transfer** | Gateway **Posted?** → End **COMPLETED** or End **FAILED** (funds, other freeze, closed, limit) |
| 11b | Ledger | Yes (CONFIRMED_FRAUD) → Task **Reject the held transfer, keep the freeze** | End **REJECTED**; the account stays frozen until an admin releases it by hand |

Optional details (true, draw them if they fit):
- While the transfer is ON_HOLD: timer **48 h** → transfer `EXPIRED`; the customer may **cancel** it → `CANCELLED`.
  The alert stays open; resolving it later only handles the freeze (the transfer stays as it is).
- A resolved alert is final: assign, resolve or customer answer on it is `409`.
- Fraud service down: below 2,000 the transfer goes through `UNCHECKED` and is reviewed after the fact (may
  raise an alert, but the money has moved); from 2,000 it is held `FRAUD_UNAVAILABLE` and a job asks again every
  minute. Better as a note than a branch: it is about the pre-check, not the alert review.
