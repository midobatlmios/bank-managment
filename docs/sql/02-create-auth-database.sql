-- Run as a MySQL administrator (task 3.1). Same pattern as 01-create-databases.sql:
-- on first creation MySQL returns a generated password; store it in AUTH_DB_PASSWORD
-- (or set your own with ALTER USER), never in source control.
-- auth_user can only touch auth_db and auth_test: database per service (DESIGN §3).

CREATE DATABASE IF NOT EXISTS auth_db
    CHARACTER SET utf8mb4
    COLLATE utf8mb4_0900_ai_ci;

CREATE DATABASE IF NOT EXISTS auth_test
    CHARACTER SET utf8mb4
    COLLATE utf8mb4_0900_ai_ci;

CREATE USER IF NOT EXISTS 'auth_user'@'localhost'
    IDENTIFIED BY RANDOM PASSWORD;

REVOKE ALL PRIVILEGES, GRANT OPTION
    FROM 'auth_user'@'localhost';

GRANT ALL PRIVILEGES ON auth_db.*
    TO 'auth_user'@'localhost';

GRANT ALL PRIVILEGES ON auth_test.*
    TO 'auth_user'@'localhost';

SHOW GRANTS FOR 'auth_user'@'localhost';
