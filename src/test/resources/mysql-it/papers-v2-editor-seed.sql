UPDATE offices SET office = 'Крылова' WHERE id = 1;
CREATE TABLE users (
    id INT AUTO_INCREMENT PRIMARY KEY, name VARCHAR(255), password VARCHAR(255), roles VARCHAR(255),
    account_instance_uuid BINARY(16) NOT NULL UNIQUE
) ENGINE=InnoDB;
UPDATE offices SET office = 'Маркса' WHERE id = 2;
UPDATE papers SET cell = 'А-01', name = 'Пластик матовый' WHERE id = 11;
UPDATE papers SET cell = 'А-02', name = 'Офсетная бумага' WHERE id = 12;
UPDATE papers SET cell = 'Б-01', name = 'Мелованная бумага' WHERE id = 21;
INSERT INTO papers (id, cell, name, density, width, height, sheets, date_of_changes, office_id) VALUES
    (22, 'А-10', 'Мелованная бумага глянцевая', 300, 660, 960, 120, '2025-01-04 10:00:00', 1),
    (23, 'Б-02', 'Дизайнерская бумага белая', 290, 700, 1000, 20, '2025-01-05 10:00:00', 2),
    (24, 'Б-03', 'Калька', 100, 640, 900, 0, '2025-01-06 10:00:00', 2);
