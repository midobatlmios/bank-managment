# Bank Management

[![CI](https://github.com/midobatlmios/bank-managment/actions/workflows/ci.yml/badge.svg)](https://github.com/midobatlmios/bank-managment/actions/workflows/ci.yml)

A personal learning project for building a bank ledger and payments engine with Java 17, Spring Boot 4, MySQL, and RabbitMQ. See the [design](docs/DESIGN.md) for the architecture and implementation plan.

## Running the services

Start MySQL and [RabbitMQ](#rabbitmq) first, set the keys described below, and build once with `mvn -DskipTests package`. Then
start each service in its own terminal:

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

Clients only talk to the gateway, `http://localhost:8080`. It passes requests on to auth-service
(8081), ledger-service (8082), fraud-service (8083) and notification-service (8084), and needs no keys of its own. Browsers may call it only from
`FRONTEND_URL` (default `http://localhost:5173`). Swagger UI is on each service, for example
`http://localhost:8082/swagger-ui/index.html`, not on the gateway.

ledger-service asks fraud-service about every transfer (DESIGN §8.5). If fraud-service isn't running,
or takes more than 800 ms, transfers under 2,000 still go through (marked `UNCHECKED`) and bigger ones
wait `ON_HOLD`.

To see everything work together, run [docs/http/e2e.http](docs/http/e2e.http) step by step: signup, KYC,
account, deposit, transfer and statement, all through the gateway.

To see the fraud workflow, run [docs/http/fraud.http](docs/http/fraud.http) the same way (fraud-service and
RabbitMQ running too): a big transfer is held and then released by an employee, and a blocked one freezes
the account until the alert is resolved.

Prefer Postman? Import [docs/http/e2e.postman_collection.json](docs/http/e2e.postman_collection.json) and fill
in its two password variables. Never commit an exported copy: it can contain your passwords and tokens.

## Tests on GitHub

Every push and pull request runs the full `mvn verify` on GitHub's machine
([.github/workflows/ci.yml](.github/workflows/ci.yml)), with the same MySQL, RabbitMQ and JDK as here. The badge
at the top shows the last result. When a run fails, its page has a `test-reports` file to download: the
same reports as in `target/surefire-reports`. Nothing to set up: the workflow makes up its own passwords
for each run.

## Databases

Each service has its own schema, test schema and MySQL user. Create them once by running the scripts in
[docs/sql](docs/sql) as a MySQL administrator. MySQL shows each new user's generated password one time:
store it in `LEDGER_DB_PASSWORD`, `AUTH_DB_PASSWORD`, `FRAUD_DB_PASSWORD` or `NOTIFICATION_DB_PASSWORD` (user environment
variables; open a new terminal afterwards). The tables are created by the services themselves (Flyway).

## RabbitMQ

RabbitMQ carries the events between services (DESIGN §11). `mvn verify` needs it running too.

Start it in its own terminal and leave it open (Ctrl+C stops it):

```powershell
& "$env:USERPROFILE\tools\rabbitmq_server-4.4.1\sbin\rabbitmq-server.bat"
```

The management page is `http://localhost:15672`, user `guest`, password `guest` (RabbitMQ's built-in
user, which only works from the same machine). After auth-service and ledger-service have started,
it shows the exchanges `banking.events` and `banking.dlx`, and the queues `ledger.events` and
`ledger.events.dlq`. The services start without RabbitMQ as well; they only log a warning.

Installing it on a new PC, once:

1. Unzip [Erlang](https://github.com/erlang/otp/releases) and
   [RabbitMQ](https://github.com/rabbitmq/rabbitmq-server/releases) (the `win64` and `windows` zips,
   versions in [docs/VERSIONS.md](docs/VERSIONS.md)) into the `tools` folder of your user folder, and
   set the `ERLANG_HOME` environment variable to the Erlang folder.
2. Make it listen on this PC only. In `%APPDATA%\RabbitMQ\rabbitmq.conf`:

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

3. In the `sbin` folder, turn on the management page, then start the server:

   ```powershell
   .\rabbitmq-plugins.bat enable --offline rabbitmq_management
   ```

4. With the server running, create the virtual host for the tests (a separate space, like the
   `*_test` schemas in MySQL) and let `guest` use it:

   ```powershell
   .\rabbitmqctl.bat add_vhost bank_test
   ```

   ```powershell
   .\rabbitmqctl.bat set_permissions -p bank_test guest ".*" ".*" ".*"
   ```

## JWT signing key (auth-service)

auth-service signs access tokens with an RSA private key (RS256, see DESIGN §6.1). Other
services only ever see the public half, published at `GET /.well-known/jwks.json`.

The key file is **never committed** (`*.pem` is in `.gitignore`). Keep it outside the repository.

1. Create a 2048-bit key in PKCS#8 PEM format (OpenSSL comes with Git for Windows; run in Git Bash):

   ```bash
   mkdir -p ~/.bank-management/keys
   openssl genpkey -algorithm RSA -pkeyopt rsa_keygen_bits:2048 -out ~/.bank-management/keys/auth-private.pem
   ```

2. Point auth-service at it (PowerShell, once; open a new terminal afterwards):

   ```powershell
   [Environment]::SetEnvironmentVariable('JWT_PRIVATE_KEY_PATH', "$env:USERPROFILE\.bank-management\keys\auth-private.pem", 'User')
   ```

Only the private key file is needed: auth-service computes the public key from it, and the key id
(`kid`) is a hash of the public key, so it stays the same across restarts. Without
`JWT_PRIVATE_KEY_PATH` the service refuses to start. Tests don't need the file: the `test` profile
generates a temporary key in memory.

If you have an older key that starts with `BEGIN RSA PRIVATE KEY` (PKCS#1), convert it:
`openssl pkcs8 -topk8 -nocrypt -in old.pem -out auth-private.pem`.

ledger-service checks the tokens with the public key from auth-service
(`AUTH_JWKS_URI`, default `http://127.0.0.1:8081/.well-known/jwks.json`). It can start first, but
auth-service must be running before the first call with a token, otherwise the ledger answers 503.

## National ID keys (auth-service)

National IDs are stored encrypted (AES-256-GCM) plus a fingerprint (HMAC-SHA256) for the
uniqueness check (DESIGN §6.4). That needs two **different** keys of 32 random bytes each,
Base64-encoded, in `NATIONAL_ID_AES_KEY` and `NATIONAL_ID_HMAC_KEY`. Never commit them.

Create them once (PowerShell; open a new terminal afterwards):

```powershell
foreach ($name in 'NATIONAL_ID_AES_KEY','NATIONAL_ID_HMAC_KEY') { $b = New-Object byte[] 32; [System.Security.Cryptography.RandomNumberGenerator]::Create().GetBytes($b); [Environment]::SetEnvironmentVariable($name, [Convert]::ToBase64String($b), 'User') }
```

**Don't lose or change them** once real data exists: with another AES key the stored IDs can't be
decrypted, and with another HMAC key the uniqueness check no longer finds existing IDs.
Without them auth-service refuses to start. Tests don't need them (random keys in memory).

## Service keys

Services call each other's `/internal/**` endpoints with a shared key, sent as `X-Service-Name` +
`X-Service-Key` (DESIGN §6.2). There is one key per caller and callee, and both sides read the same
environment variable. auth-service and ledger-service both need `SERVICE_KEY_LEDGER_TO_AUTH`, and
fraud-service and ledger-service both need `SERVICE_KEY_LEDGER_TO_FRAUD`. Each must have at
least 32 characters, and a service refuses to start without its key. Never commit them.

Create each once (PowerShell; open a new terminal afterwards):

```powershell
$b = New-Object byte[] 32; [System.Security.Cryptography.RandomNumberGenerator]::Create().GetBytes($b); [Environment]::SetEnvironmentVariable('SERVICE_KEY_LEDGER_TO_AUTH', [Convert]::ToBase64String($b), 'User')
```

```powershell
$b = New-Object byte[] 32; [System.Security.Cryptography.RandomNumberGenerator]::Create().GetBytes($b); [Environment]::SetEnvironmentVariable('SERVICE_KEY_LEDGER_TO_FRAUD', [Convert]::ToBase64String($b), 'User')
```

The ledger uses it to check the user when an account is opened (`AUTH_BASE_URL`, default
`http://127.0.0.1:8081`). Without auth-service, opening an account answers 503.

To replace a key, set a new value and restart both services. Tests don't need it (random key in memory).

## First admin (auth-service)

At startup, if no ADMIN exists yet, auth-service creates one (DESIGN §17) from:

- `INITIAL_ADMIN_EMAIL` (default `admin@bank.local`)
- `INITIAL_ADMIN_PASSWORD` (10 to 72 bytes; never committed)

The password is **temporary**: the first login gives a token that only works for
change-password. Without `INITIAL_ADMIN_PASSWORD` no admin is created (a warning is logged) and
the service starts anyway. Once an admin exists, the variables are ignored: the seed never
creates a second admin or resets a password. That admin then creates staff with `POST /api/staff`,
which returns a random temporary password once.

## Password reset emails (auth-service)

auth-service sends reset links itself over SMTP. In development the emails go to **GreenMail** on this PC
(`SMTP_HOST=127.0.0.1`, `SMTP_PORT=1025`; `scripts/start-bank.ps1` starts it). Read them with
`.\scripts\show-emails.ps1` (`-To <address>`, `-Last <n>`, `-Clear`); they are kept in memory, so Stop Bank deletes them.
Without those two variables they go to Mailtrap's sandbox, with `SMTP_USERNAME` / `SMTP_PASSWORD` from your Mailtrap inbox.
`FRONTEND_URL` (default `http://localhost:5173`) is used to build the link, and `MAIL_FROM` is the
sender. Without SMTP credentials the service still starts; only the reset emails fail (logged).
Tests never send email: they use a fake sender that records the messages.

## Notification emails (notification-service)

notification-service uses the same variables (`SMTP_*`, `MAIL_FROM`, `FRONTEND_URL`). Emails are
queued in `email_deliveries` and sent by a job every 10 seconds: 3 tries (waits of 1 then 4 minutes),
then `FAILED` with the error in `last_error`. Without SMTP credentials the service still works; the
emails just end `FAILED`, and the in-app notifications are not affected. To watch them:

```sql
SELECT id, to_email, status, attempts, next_attempt_at, last_error FROM notification_db.email_deliveries ORDER BY id DESC LIMIT 10;
```
