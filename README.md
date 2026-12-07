# Bank Management

A personal learning project for building a bank ledger and payments engine with Java 17, Spring Boot 4, MySQL, and RabbitMQ. See the [design](docs/DESIGN.md) for the architecture and implementation plan.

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

auth-service sends reset links itself over SMTP (Mailtrap in development). Set `SMTP_USERNAME` and
`SMTP_PASSWORD` from your Mailtrap inbox (`SMTP_HOST` / `SMTP_PORT` default to Mailtrap's sandbox).
`FRONTEND_URL` (default `http://localhost:5173`) is used to build the link, and `MAIL_FROM` is the
sender. Without SMTP credentials the service still starts; only the reset emails fail (logged).
Tests never send email: they use a fake sender that records the messages.
