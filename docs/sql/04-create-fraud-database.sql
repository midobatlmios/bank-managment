-- Run as a MySQL administrator (task 5.1). Same pattern as 01-create-databases.sql:
-- on first creation MySQL returns a generated password; store it in FRAUD_DB_PASSWORD
-- (or set your own with ALTER USER), never in source control.
-- fraud_user can only touch its own two schemas: database per service (DESIGN §3).

CREATE DATABASE IF NOT EXISTS fraud_db
    CHARACTER SET utf8mb4
    COLLATE utf8mb4_0900_ai_ci;

CREATE DATABASE IF NOT EXISTS fraud_test
    CHARACTER SET utf8mb4
    COLLATE utf8mb4_0900_ai_ci;

CREATE USER IF NOT EXISTS 'fraud_user'@'localhost'
    IDENTIFIED BY RANDOM PASSWORD;

REVOKE ALL PRIVILEGES, GRANT OPTION
    FROM 'fraud_user'@'localhost';

GRANT ALL PRIVILEGES ON fraud_db.*
    TO 'fraud_user'@'localhost';

GRANT ALL PRIVILEGES ON fraud_test.*
    TO 'fraud_user'@'localhost';

SHOW GRANTS FOR 'fraud_user'@'localhost';
