DELIMITER //
CREATE TRIGGER users_immutable_instance BEFORE UPDATE ON users FOR EACH ROW
BEGIN
    IF NOT (OLD.account_instance_uuid <=> NEW.account_instance_uuid) THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Account instance UUID is immutable';
    END IF;
END//
DELIMITER ;
