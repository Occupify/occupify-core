-- V14__add_banned_to_user_status.sql
-- Allows BANNED status for locked user accounts synced from administration/identity

ALTER TABLE users DROP CONSTRAINT IF EXISTS users_status_check;
ALTER TABLE users ADD CONSTRAINT users_status_check
    CHECK (UPPER(status) IN ('ACTIVE', 'INACTIVE', 'BANNED', 'DELETED'));
