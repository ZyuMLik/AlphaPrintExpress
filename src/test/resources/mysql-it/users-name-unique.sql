-- Existing audited index signature: UNIQUE users_pk(name), entire column, MySQL 5.7 BTREE.
-- Test container only. This is not a migration for the application database.
ALTER TABLE users ADD UNIQUE INDEX users_pk (name);
