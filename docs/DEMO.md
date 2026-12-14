# Full demo in the browser (task 7.30)

The Phase 7 demo of DESIGN §18: **signup → KYC → deposit → transfer → fraud hold → resolve**, done only
in the browser at http://localhost:5173. About 15 minutes. Tick each box as you go. The words in
quotes are what the screens say (checked in the run of 2026-12-13, below).

## Before you start

- [ ] MySQL 8.4 and RabbitMQ are running, then the bank: `.\scripts\start-bank.ps1` (all five services "up").
- [ ] The frontend (port 5173): Start Bank starts it too since task 7B.0, and opens the login page.
- [ ] You know the passwords of one **employee** and one **admin** (in dev: the `E2E_PASSWORD` user
      environment variable; never write them here).
- [ ] Two ACTIVE customer accounts, owned by someone else, that the new customer has never paid. Write
      their numbers here before you start:
      - small payment to: `____ ____ ____ ____ ____ ____`
      - big payment to: `____ ____ ____ ____ ____ ____`

One browser holds one session: each role change below is **Log out** (top right), then log in as the
next person. Log in with the right email: a customer who reaches a back-office page sees "No access".

## 1. Signup (the customer)

- [ ] Log in page → **Open an account**. Fill in the form with a new email, phone and national ID, and a
      password (10+ characters, upper case, lower case, a digit). **Sign up**.
- [ ] "Welcome, … Your identity check is pending." The customer can't open an account yet.
- [ ] Log out.

## 2. KYC, account, deposit (an employee)

- [ ] Log in as the employee → **KYC queue**: the new customer is listed (oldest first) → **Review** →
      **Verify** → "Yes, verify" (final: a verification can't be undone). The queue empties.
- [ ] **Customers** → search the customer's email → their name → "Open an account": Current Account →
      **Open the account**. The account appears with its number.
- [ ] On the account row, **Cash desk**: the account number is already filled in, with the owner and the
      balance 0.00 → Deposit, amount 25,000 → **Review** → "Check before confirming" → **Confirm deposit**.
      Result: "Deposit of MAD 25,000.00 recorded for …".
      (Under 50,000 one employee is enough. From 50,000 a colleague must approve, task 7.25.)
- [ ] Log out.

## 3. Limits (an admin)

A new Current account may send 2,000 per transfer and 5,000 a day: too little for the fraud step.

- [ ] Log in as the admin → **Users and staff** → search the customer's email → their name (opens the
      customer page) → the account number (opens the account) → **Change limits**: per transfer 25,000,
      per day 50,000 → **Save limits**. The Limits panel shows the new values.
- [ ] Log out.

## 4. Transfers and the fraud hold (the customer)

- [ ] Log in as the customer. **My accounts**: the account with MAD 25,000.00.
- [ ] **Send money** → the small-payment account (the owner's name shows under it) → 500 →
      **Review the transfer** → **Send**. Result: "Sent".
- [ ] **Send another** → the big-payment account → 20,000 → **Review the transfer** → **Send**.
      Result: **"Waiting for a check"**: "The money has not left your account yet. A decision comes by …"
      (2 days later). Why: High amount (≥ 20,000: 40 points) + First payment to this account (30) = 70
      → REVIEW.
- [ ] **Security alerts**: the transfer, "Waiting for the bank", "Was this you?" → **Yes, it was me** →
      confirm. "You said this transfer was yours."
- [ ] **My accounts**: MAD 24,500.00. Only the 500 has left.
- [ ] Log out.

## 5. Resolve (an employee or an admin)

- [ ] Log in as staff → **Fraud alerts**: the newest is **High**, score 70, "High amount, First payment to
      this account", Open → open it. It shows the two rules in words, the customer, "Customer's answer:
      Says the transfer is theirs", and the transfer "On hold" with its "Decide by".
- [ ] **Resolve** → "False positive: the customer is fine" → notes (who you called, what you checked) →
      **Resolve** → confirm **Resolve** ("This is final").
- [ ] Within a few seconds the transfer panel says **Sent** (the ledger ran it after the decision), and the
      Decision panel shows the outcome, who and when.
- [ ] **Held transfers**: "No transfer is on hold."
- [ ] Log out.

## 6. The customer sees the result

- [ ] Log in as the customer. **My accounts**: MAD **4,500.00**.
- [ ] **My transfers**: the 20,000 and the 500, both "Sent".
- [ ] The bell → **Notifications**, in the customer's language, newest first: transfer done (20,000),
      alert closed, transfer on hold, transfer done (500), cash deposit, account opened, identity
      verified, welcome.

## Proof (optional)

- [ ] Admin → **Reconciliation** → **Run now** → after about half a minute: **OK**. Every entry is balanced,
      every balance equals its postings, the trial balance is even.

## Last run

| Date | Who | Result | Notes |
|---|---|---|---|
| 2026-12-13 | By hand in the browser, on battery | All steps pass | Customer Sara Demo (user 1025, account 1024); small payment to account 1019, big to 1022; alert #5413 resolved by employee Karim Idrissi; transfers 694428 (ALLOW) and 694429 (REVIEW 70 → COMPLETED); balance 4,500.00; reconciliation run #21 OK. |
