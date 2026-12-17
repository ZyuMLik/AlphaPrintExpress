ALTER TABLE users MODIFY COLUMN account_instance_uuid BINARY(16) NOT NULL;
ALTER TABLE users ADD CONSTRAINT uq_users_instance UNIQUE (account_instance_uuid);
