-- Run as a MySQL administrator. On first creation, MySQL returns a generated
-- password; store it in LEDGER_DB_PASSWORD, never in source control. IF NOT
-- EXISTS preserves the password of an account that was already created.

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
