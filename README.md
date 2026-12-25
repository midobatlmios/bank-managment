# Bank Management

[![CI](https://github.com/midobatlmios/bank-managment/actions/workflows/ci.yml/badge.svg)](https://github.com/midobatlmios/bank-managment/actions/workflows/ci.yml)

A small bank that runs on one computer. Customers open accounts and send money, employees check
identities, handle cash and decide on suspicious transfers, and administrators run the bank.

It is a personal learning project, built around one question: **how do you move money so that none is
ever lost, created or sent twice**, even when many people pay at the same moment, or when part of the
system is down?

Built with Java 17, Spring Boot 4, MySQL 8.4, RabbitMQ, React and TypeScript.

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/screenshots/desktop-fraud-alert-dark.png">
  <img alt="The page of a fraud alert: risk score 70 out of 100, the two rules that fired, the customer's answer, the transfer of 20,000 dirhams on hold, and a form to decide" src="docs/screenshots/desktop-fraud-alert-light.png">
</picture>

*What an employee sees when a transfer looks suspicious: why it is on hold, what the customer answered,
and the decision to make.*

**The short version**

- Five services, each with one job. Only one of them can move money.
- Every movement of money is written twice, as in real accounting: one account gives, another receives
  the same amount. A job proves every night that the books are right.
- 100 transfers at the same moment, from an account that can pay for 50: exactly 50 go through.
- About 300 transfers per second on one laptop with 200 users at once, and the books still balanced
  afterwards.
- 1,422 backend tests and 506 frontend tests (December 2026).

**Contents:** [What it does](#what-it-does) · [How it is built](#how-it-is-built) ·
[How the money stays right](#how-the-money-stays-right) · [Results](#results) ·
[How to run it](#how-to-run-it) · [Tests](#tests) · [Where things are](#where-things-are) ·
[Limits, and what comes next](#limits-and-what-comes-next)

## What it does

| Who | What they can do |
|---|---|
| **Customer** | Sign up, and open a current or a savings account once their identity is confirmed. Send money: the app shows the receiver's masked name before anything leaves. Follow the balance, the money in and out per month, and the statement (as a CSV file too). Cancel a transfer that is on hold. Answer "Was this you?" when a transfer looks unusual. |
| **Employee** | Confirm identities (KYC, "know your customer"). Find customers and open accounts for them. Take cash deposits and withdrawals; from 50,000 MAD a second person must approve. Freeze and unfreeze accounts. Decide on fraud alerts and on the transfers they hold. |
| **Administrator** | Create staff, lock and unlock users. Set the products (fees, interest, limits), one account's limits, and the fraud rules. Start a reconciliation (the check of the books). See the bank in numbers and the health of each service. Through the API only: change someone's role, reverse a journal entry, and send a message to everybody. |
| **The bank by itself** | Charge the monthly fee and pay the interest on the 1st. Let a transfer on hold expire after 48 hours without a decision. Check the books every night at 03:00. Tell people what happened, in the app within seconds and by email, in French or English. |

<table>
  <tr>
    <th width="50%">A customer's home page</th>
    <th width="50%">The administrator's home page</th>
  </tr>
  <tr>
    <td valign="top">
      <picture>
        <source media="(prefers-color-scheme: dark)" srcset="docs/screenshots/desktop-customer-home-dark.png">
        <img alt="Total balance, one account with its balance over 90 days, money in and out per month, and the latest transfers" src="docs/screenshots/desktop-customer-home-light.png">
      </picture>
    </td>
    <td valign="top">
      <picture>
        <source media="(prefers-color-scheme: dark)" srcset="docs/screenshots/desktop-admin-home-dark.png">
        <img alt="What waits for a decision, the health of the five services, and charts: money sent per day, transfers by status, accounts per product, fraud alerts, the last reconciliation" src="docs/screenshots/desktop-admin-home-light.png">
      </picture>
    </td>
  </tr>
</table>

The app on a phone. Every page has a light and a dark version:

<table>
  <tr>
    <td width="25%"><picture><source media="(prefers-color-scheme: dark)" srcset="docs/screenshots/phone-customer-home-dark.png"><img alt="Phone: a customer's home page" src="docs/screenshots/phone-customer-home-light.png"></picture></td>
    <td width="25%"><picture><source media="(prefers-color-scheme: dark)" srcset="docs/screenshots/phone-transfers-dark.png"><img alt="Phone: a customer's transfers" src="docs/screenshots/phone-transfers-light.png"></picture></td>
    <td width="25%"><picture><source media="(prefers-color-scheme: dark)" srcset="docs/screenshots/phone-fraud-alert-dark.png"><img alt="Phone: a fraud alert, seen by an employee" src="docs/screenshots/phone-fraud-alert-light.png"></picture></td>
    <td width="25%"><picture><source media="(prefers-color-scheme: dark)" srcset="docs/screenshots/phone-admin-home-dark.png"><img alt="Phone: the administrator's home page" src="docs/screenshots/phone-admin-home-light.png"></picture></td>
  </tr>
</table>

## How it is built

```mermaid
flowchart TB
    app["React app<br/>port 5173"] --> gateway["gateway<br/>port 8080"]
    gateway --> services
    subgraph services ["Four services, each with its own database"]
        direction LR
        ledger["ledger-service<br/>port 8082"] -->|"is this customer verified?"| auth["auth-service<br/>port 8081"]
        ledger --- ledgerdb[("ledger_db")]
        ledger -->|"is this transfer suspicious?"| fraud["fraud-service<br/>port 8083"]
        auth --- authdb[("auth_db")]
        fraud --- frauddb[("fraud_db")]
        notification["notification-service<br/>port 8084"] --- notificationdb[("notification_db")]
    end
    services <-.->|"events"| rabbitmq(["RabbitMQ"])
    style services fill:none,stroke:#8b949e
```

A solid arrow is a call that waits for its answer. The dotted arrow stands for events ("this transfer is
completed"): they are sent a moment later, and nobody waits for them. auth-service only sends events,
notification-service only reads them, and the other two do both.

| Part | Its job |
|---|---|
| gateway | The only door from outside. Checks the login token, limits login tries and lookups of account numbers, and passes each request on. |
| auth-service | Users, logins, roles, identity checks. |
| ledger-service | Accounts, balances, the journal, transfers, the cash desk, the reconciliation. **The only service that moves money.** |
| fraud-service | Gives each transfer a risk score and raises alerts. |
| notification-service | The inbox, the live counter on the bell, the emails. |

Three choices explain most of the design:

1. **All the money is in one service.** Balances and journal sit in the same database, so a transfer is
   one database transaction: it happens completely, or not at all.
2. **Each service has its own database.** No service reads another one's tables.
3. **A service calls another one only when it needs the answer right now.** There are two such calls, the
   two questions in the diagram. Everything else is an event, so a payment never waits for an email, and
   nothing is lost while notification-service is down.

### What happens when a customer presses Send

1. The app sends the transfer with an **idempotency key**: a random id for this one press of the button.
   If the answer gets lost, the app asks again with the same key, and the bank repeats its first answer
   instead of paying twice.
2. ledger-service checks that the account belongs to this customer, that the receiver exists and that the
   amount is within the limit per transfer.
3. It asks fraud-service, and waits 0.8 seconds at most. Five rules give points: high amount, many
   transfers in a few minutes, first payment to this account, payment at night, several refused transfers
   just before. Under 50 points the transfer goes on. From 50 it waits for an employee. From 80 it is
   blocked and the account is frozen.
   **No answer in time?** Under 2,000 MAD the transfer goes on and is checked afterwards. From 2,000 MAD
   it waits, and ledger-service asks again every minute.
4. **One database transaction** does the rest: lock both accounts, check the money and the daily limit,
   write the two sides of the journal entry, change both balances, and save the event and the answer. If
   one step fails, no money moves, and the transfer is saved as failed, with the reason.
5. About a second later the event leaves for RabbitMQ. notification-service tells both customers, and
   fraud-service remembers the result for its next checks.

### Security

- A login gives a token signed with a private key (RS256) that works for 10 minutes. The gateway **and**
  every service check it themselves.
- The cookie that renews the login works once, and scripts on the page can't read it. If it comes back a
  second time, somebody has probably copied it, so the whole session is closed.
- Passwords are stored with BCrypt. Five wrong tries lock the user for 15 minutes, and one address gets
  20 login tries a minute.
- National ID numbers are encrypted in the database.
- Somebody else's account or transfer answers "not found", so nobody can find out which ids exist.
- The services talk to each other with their own keys, on addresses the gateway never opens to the outside.
- Every action of the staff is kept in an audit log.

## How the money stays right

| What could go wrong | What prevents it |
|---|---|
| Money appears or disappears | **Double entry.** Each movement takes from one account and gives the same amount to another. A single class, `PostingService`, may change a balance; a test fails the build if any other class does. |
| Two transfers spend the same money | **Locks.** The account is locked before its balance and its daily limit are read, so the second transfer sees what the first one left. |
| Two transfers wait for each other forever | The locks are always taken in the same order, the smallest account id first. |
| A double click or a repeated request pays twice | **Idempotency keys.** The same key always gets the first answer back. |
| RabbitMQ is down and an event is lost | **Outbox.** The event is saved in the same transaction as the money, and sent when RabbitMQ is back. |
| An event arrives twice | Each service writes down the events it has handled, and skips one it knows. |
| A mistake gets through anyway | **Reconciliation.** Every night the bank adds up every entry again: does each balance match, and do all debits equal all credits? It never repairs anything. It reports, and the administrators are told. |

## Results

### Many people paying at the same moment

These tests start many threads at the same instant, on a real MySQL. They run with every build.

| What happens at once | Result |
|---|---|
| 100 transfers of 10.00 from an account with 500.00 | Exactly 50 go through, 50 are refused, and the account ends at 0.00 |
| 2,000 random transfers between 20 accounts, 50 at a time | No deadlock, and the total is the same as before |
| The same request, 20 times | The money moves once, and all 20 get the same answer |
| 20 transfers of 100.00, with a daily limit of 1,000.00 | Exactly 10 go through |
| 50 cash deposits | None waits for the bank's own cash account, which would put all deposits in one queue |

The reconciliation also runs after every test of ledger-service that uses the database, so a test that
leaves the books wrong by one cent fails.

### How fast it is

[k6](https://k6.io) played 200 users at once, on 1,000 accounts, for three minutes at full load (December
2026). One laptop ran everything: k6, the five services, MySQL and RabbitMQ. So these numbers are for
comparing with each other, not with a real bank's.

| What the users do | Per second | Half are faster than | 95% are faster than | Errors | Books balanced |
|---|---|---|---|---|---|
| Transfers between random accounts | **297** transfers | 0.49 s | 1.21 s | 0 | Yes |
| Everybody sends from the same 5 accounts | **151** transfers | 1.08 s | 2.29 s | 0 | Yes |
| Reading statements | **1,549** pages | 0.07 s | 0.30 s | 1 in 418,264 | Yes |
| Both together: transfers | **104** transfers | 0.73 s | 1.58 s | 0 | Yes |
| Both together: statements | **243** pages | 0.31 s | 0.72 s | 1 in 65,538 | Yes |

On the 5 busy accounts each transfer waits for the one before it. That costs half the speed, and nothing
else: no error, no wrong balance.

### What the measurements decided

| Question | What was measured | Decision |
|---|---|---|
| How strictly must a money transaction be separated from the others? | With MySQL's default (REPEATABLE READ) and one read before the lock: 0 of 10 runs correct. With READ COMMITTED: 10 of 10 | READ COMMITTED, and the lock comes first ([report](docs/results/isolation-experiment.md)) |
| Lock the account first, or try and start again after a collision? | On the 5 busy accounts: 120 answers per second with the lock first; 76 with new tries, and 8.9% of those were "busy, try again" | Locks ([report](docs/results/optimistic-locking.md)) |
| What does the index for statements bring? | 1,559 pages per second with account and date in the index, 919 with the account only | Keep both columns ([report](docs/results/index-experiment.md)) |
| Can the events keep up with the transfers? | Fetching the next events read 357,098 rows each time; a new index made it 100. Then, at the end of a run, 66,825 events were still waiting with batches of 100, and 1,538 with batches of 500 | The new index and batches of 500 ([report](docs/results/outbox-experiment.md)) |
| Is anything lost when RabbitMQ stops? | 20 transfers made while it was off all went through. After the restart all 40 notifications arrived, none twice | The outbox does its job ([report](docs/results/rabbitmq-outage.md)) |

Compare inside a row, not with the table above: the laptop was not equally fast on every day. All the
conditions and numbers are in the [baseline](docs/results/baseline.md) and on
[one page with everything](docs/results/SUMMARY.md). To run the load tests yourself, see
[load-tests/README.md](load-tests/README.md).

## How to run it

These steps are for Windows and PowerShell, where the project was built. Do steps 1 to 4 once, then 5 each
time. Run the commands from the folder of the project.

### 1. Install the programs

| Program | Version | What for |
|---|---|---|
| JDK | 17, a recent update | The services. Morocco changed its time zone on 20 September 2026: with an older update the bank's days start one hour off |
| Maven | 3.9 or newer | The build |
| MySQL | 8.4, not MariaDB | The databases |
| RabbitMQ, with Erlang | 4.4.1, with Erlang 28 | The events (installed in step 3) |
| Node.js | 22 or newer | The app |
| OpenSSL | Any; it comes with Git for Windows | Making one key |

Useful but not needed: [Zipkin](https://zipkin.io/pages/quickstart) shows the way of a request through the
services, and [GreenMail](https://greenmail-mail-test.github.io/greenmail/) catches the bank's emails on
your own computer. The exact versions are in [docs/VERSIONS.md](docs/VERSIONS.md).

### 2. Databases

Each service has its own database, a second one for its tests, and its own MySQL user. Start MySQL and
connect as its administrator:

```powershell
& "C:\Program Files\MySQL\MySQL Server 8.4\bin\mysql.exe" -u root -p
```

Then run the four scripts of [docs/sql](docs/sql):

```sql
source docs/sql/01-create-databases.sql
source docs/sql/02-create-auth-database.sql
source docs/sql/03-create-notification-database.sql
source docs/sql/04-create-fraud-database.sql
```

Each script shows the password MySQL made for its new user, **one time only**. Save it in the variable of
that service: `LEDGER_DB_PASSWORD` (script 1), `AUTH_DB_PASSWORD` (2), `NOTIFICATION_DB_PASSWORD` (3) and
`FRAUD_DB_PASSWORD` (4). This command asks for the password, so it doesn't stay in your command history:

```powershell
[Environment]::SetEnvironmentVariable('LEDGER_DB_PASSWORD', (Read-Host 'Password of ledger_user'), 'User')
```

The services create their tables themselves when they start (Flyway).

### 3. RabbitMQ

1. Unzip [Erlang](https://github.com/erlang/otp/releases) and
   [RabbitMQ](https://github.com/rabbitmq/rabbitmq-server/releases) (the `win64` and `windows` zips) into
   the `tools` folder of your user folder, and set the `ERLANG_HOME` environment variable to the Erlang
   folder.
2. Make it listen on this computer only. In `%APPDATA%\RabbitMQ\rabbitmq.conf`:

   ```ini
   listeners.tcp.local = 127.0.0.1:5672
   management.tcp.ip = 127.0.0.1
   management.tcp.port = 15672
   ```

   In `%APPDATA%\RabbitMQ\advanced.config` (the port RabbitMQ's own command-line tools use):

   ```erlang
   [{kernel, [{inet_dist_use_interface, {127,0,0,1}}]}].
   ```

   In `%APPDATA%\RabbitMQ\rabbitmq-env-conf.bat` (`localhost` as the node's name):

   ```bat
   set NODENAME=rabbit@localhost
   set RABBITMQ_NODENAME=rabbit@localhost
   set ERL_EPMD_ADDRESS=127.0.0.1
   ```

3. In RabbitMQ's `sbin` folder, turn on the management page:

   ```powershell
   .\rabbitmq-plugins.bat enable --offline rabbitmq_management
   ```

4. Start the server in its own terminal and leave it open (Ctrl+C stops it):

   ```powershell
   & "$env:USERPROFILE\tools\rabbitmq_server-4.4.1\sbin\rabbitmq-server.bat"
   ```

5. Only for the tests: with the server running, create their own virtual host (a separate space) and let
   `guest` use it. Again in the `sbin` folder:

   ```powershell
   .\rabbitmqctl.bat add_vhost bank_test
   ```

   ```powershell
   .\rabbitmqctl.bat set_permissions -p bank_test guest ".*" ".*" ".*"
   ```

### 4. Keys and passwords

The services read their secrets from environment variables, so no secret is ever in a file of this project.
**Never commit one.** [.env.example](.env.example) lists all the variables, the optional ones too; it is
only a list, no program reads it. After setting a variable, open a new terminal: the old one doesn't see it.

A service that misses a key refuses to start, and its error says which one. The tests need none of these
keys (they make their own), only the four database passwords.

#### JWT signing key

auth-service signs the login tokens with a private key. The other services only see the public half, at
`http://localhost:8081/.well-known/jwks.json`. Create the key in Git Bash, outside the project's folder:

```bash
mkdir -p ~/.bank-management/keys
openssl genpkey -algorithm RSA -pkeyopt rsa_keygen_bits:2048 -out ~/.bank-management/keys/auth-private.pem
```

Then tell auth-service where it is (PowerShell):

```powershell
[Environment]::SetEnvironmentVariable('JWT_PRIVATE_KEY_PATH', "$env:USERPROFILE\.bank-management\keys\auth-private.pem", 'User')
```

An older key that starts with `BEGIN RSA PRIVATE KEY` must be converted first:
`openssl pkcs8 -topk8 -nocrypt -in old.pem -out auth-private.pem`.

#### National ID keys

One key encrypts the national IDs (AES-256-GCM). The other makes a fingerprint of each, to refuse the same
ID twice (HMAC-SHA256). They must be two different keys:

```powershell
foreach ($name in 'NATIONAL_ID_AES_KEY','NATIONAL_ID_HMAC_KEY') { $b = New-Object byte[] 32; [System.Security.Cryptography.RandomNumberGenerator]::Create().GetBytes($b); [Environment]::SetEnvironmentVariable($name, [Convert]::ToBase64String($b), 'User') }
```

**Don't lose or change them** once there are real customers: with another first key the stored IDs can't be
read any more, and with another second key the same ID could be used twice.

#### Service keys

ledger-service calls auth-service and fraud-service with a key that both sides know, one for each pair (at
least 32 characters):

```powershell
foreach ($name in 'SERVICE_KEY_LEDGER_TO_AUTH','SERVICE_KEY_LEDGER_TO_FRAUD') { $b = New-Object byte[] 32; [System.Security.Cryptography.RandomNumberGenerator]::Create().GetBytes($b); [Environment]::SetEnvironmentVariable($name, [Convert]::ToBase64String($b), 'User') }
```

To replace a key, set a new value and restart both services.

#### First admin

At its first start auth-service creates one administrator, `admin@bank.local` (or `INITIAL_ADMIN_EMAIL`),
with a temporary password that you choose, 10 to 72 characters long:

```powershell
[Environment]::SetEnvironmentVariable('INITIAL_ADMIN_PASSWORD', (Read-Host 'Temporary password of the first admin'), 'User')
```

Without it the service starts, but there is no administrator (a warning in its log says so). Once an
administrator exists, both variables are ignored.

#### Emails (optional)

Without a mail server everything works except the emails; the messages in the app still arrive, but a
forgotten password can't be reset. To see the emails without sending any to a real person, use GreenMail:
set `SMTP_HOST` to `127.0.0.1` and `SMTP_PORT` to `1025`, and read them with `.\scripts\show-emails.ps1`
(`-To <address>`, `-Last <n>`, `-Clear`). They are kept in memory until GreenMail stops.

Without those two variables the emails go to Mailtrap's sandbox, with `SMTP_USERNAME` and `SMTP_PASSWORD`
from your Mailtrap inbox. `MAIL_FROM` is the sender, and `FRONTEND_URL` (default `http://localhost:5173`)
starts the links in the emails. An email that can't be sent is tried 3 times. To see what happened to each:

```sql
SELECT id, to_email, status, attempts, next_attempt_at, last_error FROM notification_db.email_deliveries ORDER BY id DESC LIMIT 10;
```

### 5. Running the services

**By hand.** Start MySQL and RabbitMQ, and build the services (again after each change of the code):

```powershell
mvn -DskipTests package
```

Then start each one in its own terminal:

```powershell
java -jar auth-service/target/auth-service-0.1.0-SNAPSHOT.jar
```

```powershell
java -jar ledger-service/target/ledger-service-0.1.0-SNAPSHOT.jar
```

```powershell
java -jar fraud-service/target/fraud-service-0.1.0-SNAPSHOT.jar
```

```powershell
java -jar notification-service/target/notification-service-0.1.0-SNAPSHOT.jar
```

```powershell
java -jar gateway/target/gateway-0.1.0-SNAPSHOT.jar
```

And the app, in a sixth terminal:

```powershell
cd frontend; npm install; npm run dev
```

They can start in any order, and each service needs about half a minute. RabbitMQ may even come later:
until then the events wait in the databases.

**With one command**, on the computer the project was built on:

```powershell
.\scripts\start-bank.ps1
```

It starts everything above that isn't running yet, Zipkin and GreenMail included, and opens the login page
after about a minute. `.\scripts\stop-bank.ps1` stops what it started. On another computer, first change the
paths at the top of both scripts. They also expect a MySQL whose `root` user has no password. If PowerShell
refuses to run scripts at all, use `powershell -ExecutionPolicy Bypass -File .\scripts\start-bank.ps1`.

| Address | What is there |
|---|---|
| `http://localhost:5173` | The app |
| `http://localhost:8080` | The gateway, the only address another client needs |
| `http://localhost:8082/swagger-ui/index.html` | The API of ledger-service. The same on 8081 (auth), 8083 (fraud) and 8084 (notifications) |
| `http://localhost:15672` | RabbitMQ's management page. User and password `guest`, only from the same computer |
| `http://localhost:9411` | Zipkin, if it runs |

### 6. First steps

1. Open `http://localhost:5173/login` and log in as the first administrator. The app asks you to choose
   your own password.
2. Go to **Users and staff**, then **New staff member**, and create an employee. The app shows their
   temporary password once.
3. Follow [the demo](docs/DEMO.md): sign up, confirm the identity, open an account, deposit cash, send
   money, and decide on a transfer that is held. It takes about 15 minutes. The demo sends money to two
   other customers with an account, so create those first, in the same way.

You can also do this without the app, request by request, in VS Code with its REST Client extension:
[e2e.http](docs/http/e2e.http) goes from signup to statement, and [fraud.http](docs/http/fraud.http) has a
transfer that is held and one that is blocked. The notes at the top of each file say what to set first. For
Postman there is [a collection](docs/http/e2e.postman_collection.json); never commit an exported copy of
it, because it can contain your passwords and tokens.

## Tests

The backend, with MySQL and RabbitMQ running:

```powershell
mvn verify
```

The tests use a real MySQL (the `*_test` databases) and a real RabbitMQ, because the locks, the SQL and the
events are exactly what must be proven. The build also fails if a class with business rules (in
ledger-service, or the shared code for money) has less than 80% of its lines tested.

The frontend needs nothing running, its tests play the server's part themselves. This checks the code style
and the types, runs the tests and builds the app:

```powershell
cd frontend; npm run check
```

On GitHub every push and pull request runs the full `mvn verify`
([ci.yml](.github/workflows/ci.yml)) on Linux, with its own MySQL and RabbitMQ and passwords made up for
that run. The badge at the top shows the last result. When a run fails, its page has a `test-reports` file
to download.

## Where things are

```
gateway/                the only door from outside
auth-service/           users, logins, roles, identity checks
ledger-service/         accounts, journal, transfers, cash desk, reconciliation
fraud-service/          rules, scores, alerts
notification-service/   inbox, live counter, emails
common/                 what the services share: money, errors, events, outbox
frontend/               the React app
load-tests/             the k6 scripts
scripts/                start and stop everything, read the caught emails
docs/                   everything below
```

| Document | What is in it |
|---|---|
| [DESIGN.md](docs/DESIGN.md) | The whole design: every rule, table, endpoint and decision, each with its reason |
| [DEMO.md](docs/DEMO.md) | The demo in the browser, step by step |
| [results/SUMMARY.md](docs/results/SUMMARY.md) | Every measurement on one page |
| [TASKS.md](docs/TASKS.md) | The task list the project is built from |
| [Cahier_des_charges.pdf](docs/Cahier_des_charges.pdf) | The requirements, in French |

## Limits, and what comes next

This is a project for learning, not software for real money.

- One currency, the Moroccan dirham (MAD). No cards, no loans, no payments to other banks.
- When a user is locked or changes role, a token they already have works until it expires, 10 minutes at
  most.
- One copy of each service. Running several needs a shared place for what is now in memory: the request
  limits and the live counters.
- An entry that touches a closed account can't be reversed.

The bank works from signup to reconciliation (phases 0 to 7B of the [task list](docs/TASKS.md)). Next in
phase 8: one short file for each design decision, fuller descriptions in the API pages, a test of this
README on a fresh copy, and a demo video.
