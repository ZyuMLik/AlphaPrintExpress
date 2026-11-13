-- Synthetic pre-migration schema for a full AlphaPrintExpress laboratory.
-- Apply db/migrations/papers V1-V3 after loading this fixture.
-- Passwords are synthetic BCrypt values for the local-only test users.

CREATE TABLE offices (
    id INT PRIMARY KEY,
    office VARCHAR(255)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE papers (
    id INT AUTO_INCREMENT PRIMARY KEY,
    cell VARCHAR(255) NOT NULL,
    name VARCHAR(255) NOT NULL,
    density INT NOT NULL,
    width INT NOT NULL,
    height INT NOT NULL,
    sheets INT NOT NULL,
    date_of_changes DATETIME(6),
    office_id INT
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE paper_logs (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    date_correction DATETIME(6),
    paper_old VARCHAR(255),
    paper_update VARCHAR(255),
    paper_correction VARCHAR(255),
    office_id INT
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE users (
    id INT AUTO_INCREMENT PRIMARY KEY,
    name VARCHAR(255) NOT NULL,
    password VARCHAR(255) NOT NULL,
    roles VARCHAR(255)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE paper_prices (
    id INT AUTO_INCREMENT PRIMARY KEY,
    name VARCHAR(255) NOT NULL,
    density INT NOT NULL,
    format VARCHAR(255) NOT NULL,
    price INT NOT NULL,
    price_agency INT NOT NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE prices_for_envelopes (
    id INT AUTO_INCREMENT PRIMARY KEY,
    name VARCHAR(255) NOT NULL,
    density INT NOT NULL,
    format VARCHAR(255) NOT NULL,
    price INT NOT NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE price_of_printing (
    id INT AUTO_INCREMENT PRIMARY KEY,
    chroma VARCHAR(255) NOT NULL,
    circulation_up_to1 INT NOT NULL,
    circulation_up_to5 INT NOT NULL,
    circulation_up_to10 INT NOT NULL,
    circulation_up_to20 INT NOT NULL,
    circulation_up_to30 INT NOT NULL,
    circulation_up_to50 INT NOT NULL,
    circulation_up_to100 INT NOT NULL,
    circulation_up_to200 INT NOT NULL,
    circulation_up_to300 INT NOT NULL,
    circulation_up_to500 INT NOT NULL,
    circulation_up_to1000 INT NOT NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE price_of_lamination (
    id INT AUTO_INCREMENT PRIMARY KEY,
    name VARCHAR(255) NOT NULL,
    microns INT NOT NULL,
    circulation_up_to1 INT NOT NULL,
    circulation_up_to10 INT NOT NULL,
    circulation_up_to25 INT NOT NULL,
    circulation_up_to50 INT NOT NULL,
    circulation_up_to100 INT NOT NULL,
    circulation_up_to250 INT NOT NULL,
    circulation_up_to500 INT NOT NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE price_of_lamination_agency LIKE price_of_lamination;

CREATE TABLE post_printing_processing (
    id INT AUTO_INCREMENT PRIMARY KEY,
    name VARCHAR(255) NOT NULL,
    service_type VARCHAR(255) NOT NULL,
    price DOUBLE NOT NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE plotter_circles (
    id INT AUTO_INCREMENT PRIMARY KEY,
    diameter INT NOT NULL,
    self_adhesive_paper_320x450_to_substrate INT NOT NULL,
    self_adhesive_paper_324x470_to_substrate INT NOT NULL,
    self_adhesive_paper_324x487_to_substrate INT NOT NULL,
    self_adhesive_upm_320x450_to_substrate INT NOT NULL,
    paper_320x450 INT NOT NULL,
    paper_324x470 INT NOT NULL,
    paper_324x487 INT NOT NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

INSERT INTO offices (id, office) VALUES (1, 'Krilova'), (2, 'Marksa');

INSERT INTO papers (id, cell, name, density, width, height, sheets, date_of_changes, office_id) VALUES
    (11, 'A-1', 'Untracked', 100, 320, 450, -1, '2025-01-01 10:00:00.000000', 1),
    (12, 'A-2', 'Untracked legacy', 110, 320, 450, -7, '2025-01-02 10:00:00.000000', 1),
    (21, 'B-1', 'Tracked', 300, 660, 960, 19, '2025-01-03 10:00:00.000000', 2);

INSERT INTO paper_logs (id, date_correction, paper_old, paper_update, paper_correction, office_id)
VALUES (41, '2025-01-01 10:00:00.000000', 'before', 'after', '--', 1);

INSERT INTO users (id, name, password, roles) VALUES
    (7, 'paper-lab', '$2a$04$yVdfkAzo2ScJ/zUH7NyDfearPhONqILjOYITatzQ4p3Z.AXp4jpr.', 'ROLE_ADMIN'),
    (8, 'paper-lab-super', '$2a$04$yVdfkAzo2ScJ/zUH7NyDfearPhONqILjOYITatzQ4p3Z.AXp4jpr.', 'ROLE_SUPER_ADMIN'),
    (9, 'paper-lab-both', '$2a$04$yVdfkAzo2ScJ/zUH7NyDfearPhONqILjOYITatzQ4p3Z.AXp4jpr.', 'ROLE_ADMIN,ROLE_SUPER_ADMIN');

INSERT INTO paper_prices (id, name, density, format, price, price_agency)
VALUES (1, 'Synthetic paper', 300, 'A4', 100, 120);
INSERT INTO prices_for_envelopes (id, name, density, format, price)
VALUES (1, 'Synthetic envelope', 120, 'A4', 50);
INSERT INTO price_of_printing (id, chroma, circulation_up_to1, circulation_up_to5, circulation_up_to10,
                               circulation_up_to20, circulation_up_to30, circulation_up_to50,
                               circulation_up_to100, circulation_up_to200, circulation_up_to300,
                               circulation_up_to500, circulation_up_to1000)
VALUES (1, '4+0', 10, 9, 8, 7, 6, 5, 4, 3, 2, 2, 1);
INSERT INTO price_of_lamination (id, name, microns, circulation_up_to1, circulation_up_to10,
                                 circulation_up_to25, circulation_up_to50, circulation_up_to100,
                                 circulation_up_to250, circulation_up_to500)
VALUES (1, 'Synthetic lamination', 80, 10, 9, 8, 7, 6, 5, 4);
INSERT INTO price_of_lamination_agency (id, name, microns, circulation_up_to1, circulation_up_to10,
                                        circulation_up_to25, circulation_up_to50, circulation_up_to100,
                                        circulation_up_to250, circulation_up_to500)
VALUES (1, 'Synthetic agency lamination', 80, 11, 10, 9, 8, 7, 6, 5);
INSERT INTO post_printing_processing (id, name, service_type, price)
VALUES (1, 'Synthetic binding', 'binding', 25.0);
INSERT INTO plotter_circles (id, diameter, self_adhesive_paper_320x450_to_substrate,
                             self_adhesive_paper_324x470_to_substrate,
                             self_adhesive_paper_324x487_to_substrate,
                             self_adhesive_upm_320x450_to_substrate,
                             paper_320x450, paper_324x470, paper_324x487)
VALUES (1, 100, 1, 1, 1, 1, 1, 1, 1);
