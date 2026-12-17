ALTER TABLE price_of_lamination_agency MODIFY COLUMN tariff_instance_uuid BINARY(16) NOT NULL;
ALTER TABLE price_of_lamination_agency ADD CONSTRAINT uq_agency_tariff_instance UNIQUE (tariff_instance_uuid);
