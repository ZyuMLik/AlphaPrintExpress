CREATE TABLE offices (id INT PRIMARY KEY, office VARCHAR(255)) ENGINE=InnoDB;
CREATE TABLE papers (
    id INT AUTO_INCREMENT PRIMARY KEY, cell VARCHAR(255), name VARCHAR(255),
    density INT, width INT, height INT, sheets INT, date_of_changes DATETIME(6),
    office_id INT, FOREIGN KEY (office_id) REFERENCES offices(id)
) ENGINE=InnoDB;
CREATE TABLE paper_logs (
    id BIGINT AUTO_INCREMENT PRIMARY KEY, date_correction DATETIME(6),
    paper_old VARCHAR(255), paper_update VARCHAR(255), paper_correction VARCHAR(255),
    office_id INT, FOREIGN KEY (office_id) REFERENCES offices(id)
) ENGINE=InnoDB;
INSERT INTO offices VALUES (1, 'Krilova'), (2, 'Marksa');
INSERT INTO papers VALUES
    (11, 'A-1', 'Untracked', 100, 320, 450, -1, '2025-01-01 10:00:00', 1),
    (12, 'A-2', 'Untracked legacy', 110, 320, 450, -7, '2025-01-02 10:00:00', 1),
    (21, 'B-1', 'Tracked', 300, 660, 960, 19, '2025-01-03 10:00:00', 2);
INSERT INTO paper_logs VALUES (41, '2025-01-01 10:00:00', 'before', 'after', '--', 1);
