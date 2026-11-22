-- Run as a MySQL administrator. MySQL returns the generated password; store it
-- in the local LEDGER_DB_PASSWORD environment variable, never in source control.

CREATE DATABASE IF NOT EXISTS ledger_db
    CHARACTER SET utf8mb4
    COLLATE utf8mb4_0900_ai_ci;

CREATE DATABASE IF NOT EXISTS ledger_test
    CHARACTER SET utf8mb4
    COLLATE utf8mb4_0900_ai_ci;

CREATE USER IF NOT EXISTS 'ledger_user'@'localhost'
    IDENTIFIED BY RANDOM PASSWORD;

REVOKE ALL PRIVILEGES, GRANT OPTION
    FROM 'ledger_user'@'localhost';

GRANT ALL PRIVILEGES ON ledger_db.*
    TO 'ledger_user'@'localhost';

GRANT ALL PRIVILEGES ON ledger_test.*
    TO 'ledger_user'@'localhost';

SHOW GRANTS FOR 'ledger_user'@'localhost';
