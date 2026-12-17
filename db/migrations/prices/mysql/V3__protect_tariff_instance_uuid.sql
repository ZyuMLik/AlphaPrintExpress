DELIMITER //
CREATE TRIGGER tariffs_immutable_instance BEFORE UPDATE ON price_of_lamination_agency FOR EACH ROW
BEGIN
    IF NOT (OLD.tariff_instance_uuid <=> NEW.tariff_instance_uuid) THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Tariff instance UUID is immutable';
    END IF;
END//
DELIMITER ;
