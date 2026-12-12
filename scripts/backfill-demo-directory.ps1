# Copies the demo customers (customerNNNN@demo.bank.local, profile "demo", DESIGN §17) into
# notification-service's user_directory. One-off, dev only. Run it after a demo seed.
#
#   .\scripts\backfill-demo-directory.ps1              name, language, role, status (no email)
#   .\scripts\backfill-demo-directory.ps1 -WithEmail   also their email address
#
# Why it exists: auth-service creates the demo customers without user.* events (on purpose, §17), so
# notification-service never learns their language and writes their notifications in French (§10:
# "a user we don't know yet gets French"). Publishing user.registered for them is worse: 1,000 WELCOME
# notifications, and 1,000 KYC_TO_REVIEW for every employee.
#
# What it writes is what the user.* events would give (user_id, first_name, language, role, status),
# with the user's real version from auth_db.users, under the same rule as UserDirectory: a row is only
# changed if this version is newer. So a real event that comes later still wins, and running the script
# twice changes nothing. No balance, no notification, no event.
#
# Email is left out by default: with it, a load test queues thousands of emails, and with the dev pause
# of 2 s per email (banking.mail.min-interval) real emails wait hours behind them. -WithEmail fills it,
# also in rows this script wrote before.
#
# Reads auth_db and writes notification_db on the same MySQL: a shortcut that only a dev script may take.
# The services themselves never read each other's databases (§3).
param([switch]$WithEmail)
$ErrorActionPreference = 'Stop'
$mysql = 'C:\Program Files\MySQL\MySQL Server 8.4\bin\mysql.exe'
# root without a password on 127.0.0.1, like start-bank.ps1 (the local dev MySQL).
$email = if ($WithEmail) { 'u.email' } else { 'NULL' }

$sql = @"
INSERT INTO notification_db.user_directory
    (user_id, email, first_name, language, role, aggregate_version, status, status_version)
SELECT * FROM (
    SELECT u.id, $email AS email, u.first_name, u.language, u.role, u.version AS aggregate_version,
           u.status, u.version AS status_version
    FROM auth_db.users u
    WHERE u.email LIKE '%@demo.bank.local'
) AS incoming
ON DUPLICATE KEY UPDATE
    -- Same version and no email yet: a first run without -WithEmail, now filled.
    email      = IF(incoming.aggregate_version > user_directory.aggregate_version
                    OR (incoming.aggregate_version = user_directory.aggregate_version
                        AND user_directory.email IS NULL),
                    incoming.email, user_directory.email),
    first_name = IF(incoming.aggregate_version > user_directory.aggregate_version,
                    incoming.first_name, user_directory.first_name),
    language   = IF(incoming.aggregate_version > user_directory.aggregate_version,
                    incoming.language, user_directory.language),
    role       = IF(incoming.aggregate_version > user_directory.aggregate_version,
                    incoming.role, user_directory.role),
    status     = IF(incoming.status_version > user_directory.status_version,
                    incoming.status, user_directory.status),
    -- Versions last: MySQL applies these left to right, and the IFs above must see the old ones.
    status_version    = GREATEST(user_directory.status_version, incoming.status_version),
    aggregate_version = GREATEST(user_directory.aggregate_version, incoming.aggregate_version);
SELECT COUNT(*) AS demo_customers_in_directory FROM notification_db.user_directory
WHERE user_id IN (SELECT id FROM auth_db.users WHERE email LIKE '%@demo.bank.local');
"@

$sql | & $mysql -uroot --host=127.0.0.1 --table
if ($LASTEXITCODE -ne 0) { Write-Host 'Backfill failed (is MySQL running? Start Bank starts it).' -ForegroundColor Red; exit 1 }
