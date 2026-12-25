# Full demo in the browser (tasks 7.30 and 7B.16)

The demo of DESIGN §18: **signup → KYC → deposit → transfer → fraud hold → resolve**, done only in the
browser at http://localhost:5173. Since Phase 7B everybody starts on a dashboard that shows what waits
for them, so the demo goes from dashboard to dashboard. About 15 minutes. Tick each box as you go. The
words in quotes are what the screens say (checked in the runs below).

## Before you start

- [ ] **Start Bank** (`.\scripts\start-bank.ps1`): it starts what is missing of MySQL, RabbitMQ, the five
      services and the frontend, then opens the login page.
- [ ] You know the passwords of one **employee** and one **admin** (in dev: the `E2E_PASSWORD` user
      environment variable; never write them here).
- [ ] Two ACTIVE customer accounts, owned by someone else, that the new customer has never paid. Write
      their numbers here before you start:
      - small payment to: `____ ____ ____ ____ ____ ____`
      - big payment to: `____ ____ ____ ____ ____ ____`

Type amounts without a comma: `25000`. The comma is a decimal sign here, so `25,000` is refused ("At most
2 decimals.").

One browser holds one session: each role change below is **Log out** (top right), then log in as the
next person. Log in with the right email: a customer who reaches a back-office page sees "No access".

## 1. Signup (the customer)

- [ ] Log in page → **Open an account**. Fill in the form with a new email, phone and national ID, and a
      password (10+ characters, upper case, lower case, a digit). **Sign up**.
- [ ] "Welcome, …" and "Your identity check is pending."
- [ ] Menu → **Home**: "You have no accounts yet." and "You can open an account once a bank employee has
      confirmed your identity."
- [ ] Log out.

## 2. KYC, account, deposit (an employee)

- [ ] Log in as the employee → **Go to the back office**. The dashboard: "This is what waits for you now",
      with the tiles **KYC to review**, **Cash approvals**, **Open fraud alerts** and **Held transfers**.
      The new customer is counted in the first one.
- [ ] Click the tile **KYC to review**: the new customer is listed (oldest first) → **Review** →
      **Verify** → "Yes, verify" (final: a verification can't be undone). Back on **Overview** the tile
      counts one less.
- [ ] **Customers** → search the customer's email → their name → "Open an account": Current Account is
      already chosen → **Open the account**. The account appears with its number.
- [ ] On the account row, **Cash desk**: the account number is already filled in, with the owner and the
      balance 0.00 → Deposit, amount 25000 → **Review** → "Check before confirming" → **Confirm deposit**.
      Result: "Deposit of MAD 25,000.00 recorded for …".
      (Under 50,000 one employee is enough. From 50,000 a colleague must approve, task 7.25.)
- [ ] Log out.

## 3. The bank in numbers, and the limits (an admin)

- [ ] Log in as the admin → **Go to the back office**. Under the same four tiles, only for an admin:
      - **Services**: "All services are up.", with UP for each of the five.
      - **The bank in numbers**: money sent per day, transfers by status, open accounts per product, fraud
        alerts by severity and by status, the rules that fire most, and the last reconciliation. The
        charts take a few seconds: the server counts all the transfers.
- [ ] A new Current account may send 2,000 per transfer and 5,000 a day: too little for the fraud step.
      **Users and staff** → search the customer's email → their name (opens the customer page) → the
      account number (opens the account) → **Change limits**: per transfer 25000, per day 50000 →
      **Save limits**. "Limits changed. They apply to the next transfer."
- [ ] Log out.

## 4. Transfers and the fraud hold (the customer)

- [ ] Log in as the customer. The home page: "Total balance" MAD 25,000.00, the account with its "Balance
      over 90 days" (a single dot, because the account is one day old), and "Money in and out per month":
      MAD 25,000.00 in, MAD 0.00 out.
- [ ] **Send money** on the account → the small-payment account (the owner's name shows under it) → 500 →
      **Review the transfer** → **Send**. Result: "Sent".
- [ ] **Send another** → the big-payment account → 20000 → **Review the transfer** → **Send**.
      Result: **"Waiting for a check"**: "The money has not left your account yet. A decision comes by …"
      (2 days later). Why: High amount (≥ 20,000: 40 points) + First payment to this account (30) = 70
      → REVIEW.
- [ ] Menu → **Home**: on top, "One of your transfers looked unusual. Was this you?". The total is
      MAD 24,500.00: only the 500 has left. "Latest transfers" shows the 20,000 "On hold" and the 500
      "Sent". (The alert comes a moment after the transfer. No banner yet? Open Home again.)
- [ ] **Answer** → "Waiting for the bank", "Was this you?" → **Yes, it was me** → confirm. "You said this
      transfer was yours." Back on **Home** the banner is gone.
- [ ] Log out.

## 5. Resolve (an employee or an admin)

- [ ] Log in as staff → **Go to the back office**: **Held transfers** counts 1, and **Open fraud alerts** one
      more than before (High).
- [ ] Click the tile **Held transfers**: the 20,000. Back on **Overview**, click **Open fraud alerts**: the
      newest is **High**, score 70, "High amount, First payment to this account" → open it. It shows the
      two rules in words, the customer, "Customer's answer: Says the transfer is theirs", and the
      transfer "On hold" with its "Decide by".
- [ ] **Resolve** → "False positive: the customer is fine" → notes (who you called, what you checked) →
      **Resolve** → confirm **Resolve** ("This is final").
- [ ] Within a few seconds the transfer panel says **Sent** (the ledger ran it after the decision), and the
      Decision panel shows the outcome, who and when.
- [ ] **Held transfers**: "No transfer is on hold." On **Overview** both tiles count one less.
- [ ] Log out.

## 6. The customer sees the result

- [ ] Log in as the customer. The home page: "Total balance" MAD **4,500.00**, this month MAD 25,000.00 in and
      MAD 20,500.00 out, and both transfers "Sent".
- [ ] The bell → **Notifications**, in the customer's language, newest first: transfer sent (20,000),
      alert closed, transfer on hold, transfer sent (500), cash deposit, account opened, identity
      verified, welcome. **Open** on the first one shows that transfer.
- [ ] The name in the top bar → "My profile" → **Edit**: the name and the date of birth are locked, "the bank
      has checked them against your ID". **Cancel**.
- [ ] The sun in the top bar → **Dark**: the whole app turns dark, the charts too. **Same as my computer**
      follows the computer again.
- [ ] Log out.

## 7. Proof (the admin)

- [ ] **Reconciliation** → **Run now** → after about half a minute: **OK**. "Every entry is balanced.", every
      balance equals its postings, the trial balance is even.
- [ ] **Overview**: "Last reconciliation" is this run, and "Money sent per day" counts today's two transfers:
      MAD 20,500.00 more than before the demo.

Optional, to show that the panel is live: stop one service (its process id is the last line with its name
in `.run\pids.txt`: `Stop-Process -Id …`). Within 30 seconds its line says DOWN and the others stay UP.
Start Bank starts only that one again. (Checked in task 7B.15 with notification-service: DOWN after
17.5 s.)

## On a phone

The same steps work in a window 375 px wide (Firefox: Ctrl+Shift+M; Chrome: F12, then the device button).
What is different:

- [ ] The menu is behind the button at the top left.
- [ ] Tiles, panels and charts stand under each other, and each table row is a card with its column names.
- [ ] No page scrolls sideways.

## Screenshots

In `docs/screenshots/`, 20 pictures of the runs of 2026-12-25: each screen in light and dark (`…-light.png`,
`…-dark.png`). `desktop-` is a window 1280 px wide, `phone-` 375 px wide. People and money are test data.
Empty date fields say `jj/mm/aaaa` because the browser was in French: a browser writes them in its own
language.

| Screen | `desktop-` | `phone-` | What it shows |
|---|---|---|---|
| `customer-home` | step 6 | step 4 | Total, balance over 90 days, money in and out, latest transfers; on the phone with the question "Was this you?" |
| `send-money-hold` | step 4 | | A transfer of 20,000 that waits for a check |
| `transfers` | | step 6 | The customer's transfers, one card each |
| `staff-home` | step 5 | step 5 | The employee's dashboard while a transfer is on hold |
| `fraud-alert` | step 5 | step 5 | The alert and why it was raised; on the desktop also the decision form |
| `admin-home` | step 7 | step 7 | The admin's dashboard: tiles and services; on the desktop also the bank in numbers |

## Last runs

The runs of 2026-12-25 were done by a script: headless Firefox with real clicks and typing, which read the words on
the screen at each step and measured that no page is wider than the window. Only the date of birth was
filled in by code, because a remote-controlled Firefox can't type into a date field.

| Date | Who | Result | Notes |
|---|---|---|---|
| 2026-12-25 | Script, 375 × 812 (phone), on battery | All steps pass, no page scrolls sideways | Customer Yassine Alaoui (user 1032, account 1026); transfers 694439 (ALLOW) and 694440 (REVIEW 70 → COMPLETED); alert #5416 resolved by employee Nadia Amrani; balance 4,500.00; reconciliation run #23 OK. Fixed after it: no space between the filters of "My transfers". |
| 2026-12-25 | Script, 1366 × 768, on battery | All steps pass, no page scrolls sideways | Customer Salma Bennani (user 1031, account 1025); transfers 694437 (ALLOW) and 694438 (REVIEW 70 → COMPLETED); alert #5415 resolved by employee Nadia Amrani; balance 4,500.00; reconciliation run #22 OK. Fixed during it: three charts of "The bank in numbers" could not be loaded (the count took more than 10 s), and "Balance over 90 days" was empty on an account's first day. |
| 2026-12-13 | By hand in the browser, on battery | All steps pass | Customer Sara Demo (user 1025, account 1024); small payment to account 1019, big to 1022; alert #5413 resolved by employee Karim Idrissi; transfers 694428 (ALLOW) and 694429 (REVIEW 70 → COMPLETED); balance 4,500.00; reconciliation run #21 OK. |
