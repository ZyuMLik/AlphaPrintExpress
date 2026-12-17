package com.zyumlik.springboot.alphaprintexpress.service.PricesService;

import com.zyumlik.springboot.alphaprintexpress.dto.AgencyLaminationTariffUpdate.Prices;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import static com.zyumlik.springboot.alphaprintexpress.service.PricesService.AgencyTariffOperationFormat.VERSION;
import static com.zyumlik.springboot.alphaprintexpress.service.PricesService.AgencyTariffOperationFormat.prices;
import static com.zyumlik.springboot.alphaprintexpress.service.PricesService.AgencyTariffOperationFormat.uuid;

@Repository
class AgencyTariffOperationStore {
    private final JdbcTemplate jdbc;

    AgencyTariffOperationStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    boolean reserve(AgencyTariffOperations.Command command, byte[] hash) {
        try {
            int inserted = jdbc.update("""
                    INSERT INTO agency_tariff_operations
                    (operation_id, actor_id, actor_instance_uuid, tariff_id, tariff_instance_uuid,
                     request_format, request_hash, state, created_at)
                    VALUES (?, ?, ?, ?, ?, ?, ?, 'CLAIMED', ?)
                    """, uuid(command.id()), command.actor(), uuid(command.accountInstanceUuid()),
                    command.tariffId(), uuid(command.tariffInstanceUuid()), VERSION, hash, now());
            if (inserted != 1) throw new IllegalStateException("Operation reservation was not inserted");
            return true;
        } catch (DuplicateKeyException duplicate) {
            // The reservation INSERT has one unique constraint: operation_id.
            return false;
        }
    }

    void complete(AgencyTariffOperations.Result result) {
        int count = jdbc.update("""
                UPDATE agency_tariff_operations
                SET state = ?, result_format = ?, result_code = ?, result_body = ?, completed_at = ?
                WHERE operation_id = ? AND state = 'CLAIMED' AND completed_at IS NULL
                """, result.state().name(), VERSION, result.code(),
                result.pricesAtCompletion() == null ? null : prices(result.pricesAtCompletion()),
                LocalDateTime.ofInstant(result.completedAt(), ZoneOffset.UTC), uuid(result.id()));
        if (count != 1) throw new IllegalStateException("Operation reservation was not completed");
    }

    Stored load(AgencyTariffOperations.Command command) {
        return jdbc.queryForObject("""
                SELECT actor_id, actor_instance_uuid, tariff_id, tariff_instance_uuid, request_format, request_hash,
                       state, result_format, result_code, result_body, completed_at
                FROM agency_tariff_operations WHERE operation_id = ?
                """, (row, index) -> new Stored(row.getInt("actor_id"), row.getBytes("actor_instance_uuid"),
                row.getInt("tariff_id"), row.getBytes("tariff_instance_uuid"), row.getShort("request_format"),
                row.getBytes("request_hash"), row.getString("state"), row.getShort("result_format"),
                row.getString("result_code"), row.getBytes("result_body"),
                row.getObject("completed_at", LocalDateTime.class)), uuid(command.id()));
    }

    AgencyTariffOperations.Current current(AgencyTariffOperations.Command command) {
        return jdbc.query("""
                SELECT id, name, microns, tariff_instance_uuid, circulation_up_to1, circulation_up_to10,
                       circulation_up_to25, circulation_up_to50, circulation_up_to100,
                       circulation_up_to250, circulation_up_to500
                FROM price_of_lamination_agency WHERE id = ? AND tariff_instance_uuid = ?
                """, (rs, row) -> new AgencyTariffOperations.Current(rs.getInt("id"),
                uuid(rs.getBytes("tariff_instance_uuid")), rs.getString("name"), rs.getInt("microns"),
                new Prices(rs.getInt(5), rs.getInt(6), rs.getInt(7), rs.getInt(8), rs.getInt(9), rs.getInt(10), rs.getInt(11))),
                command.tariffId(), uuid(command.tariffInstanceUuid())).stream().findFirst().orElse(null);
    }

    private static LocalDateTime now() {
        return LocalDateTime.now(ZoneOffset.UTC);
    }

    record Stored(int actor, byte[] account, int tariffId, byte[] instance, short requestFormat, byte[] hash,
                  String state, short resultFormat, String code, byte[] body, LocalDateTime completedAt) {}
}
