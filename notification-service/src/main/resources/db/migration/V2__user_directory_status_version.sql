-- Task 4.7 (DESIGN §10): one version per group of fields in user_directory.
--
-- user.* events all carry the user's version, but each one carries only some fields. With a single
-- version, user.status-changed v3 arriving before user.updated v2 would make us drop v2 and lose a
-- new email. So the status gets its own version, and a profile event only checks aggregate_version.
--
-- -1 = "no event for this group yet": auth-service's versions start at 0.
ALTER TABLE user_directory
    ADD COLUMN status_version BIGINT NOT NULL DEFAULT -1 AFTER status,
    -- Any user.* event can be the first we see (events may arrive out of order, and users created
    -- before this queue existed only show up with their next event). A row created by
    -- user.status-changed knows no email or name yet: they come with the next profile event.
    MODIFY email      VARCHAR(150) NULL,
    MODIFY first_name VARCHAR(50)  NULL,
    MODIFY language   VARCHAR(2)   NULL,
    MODIFY role       VARCHAR(20)  NULL,
    ALTER aggregate_version SET DEFAULT -1;
