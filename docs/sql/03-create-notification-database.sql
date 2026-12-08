-- Run as a MySQL administrator (task 4.5). Same pattern as 01-create-databases.sql:
-- on first creation MySQL returns a generated password; store it in NOTIFICATION_DB_PASSWORD
-- (or set your own with ALTER USER), never in source control.
-- notification_user can only touch its own two schemas: database per service (DESIGN §3).

CREATE DATABASE IF NOT EXISTS notification_db
    CHARACTER SET utf8mb4
    COLLATE utf8mb4_0900_ai_ci;

CREATE DATABASE IF NOT EXISTS notification_test
    CHARACTER SET utf8mb4
    COLLATE utf8mb4_0900_ai_ci;

CREATE USER IF NOT EXISTS 'notification_user'@'localhost'
    IDENTIFIED BY RANDOM PASSWORD;

REVOKE ALL PRIVILEGES, GRANT OPTION
    FROM 'notification_user'@'localhost';

GRANT ALL PRIVILEGES ON notification_db.*
    TO 'notification_user'@'localhost';

GRANT ALL PRIVILEGES ON notification_test.*
    TO 'notification_user'@'localhost';

SHOW GRANTS FOR 'notification_user'@'localhost';
