package com.zyumlik.springboot.alphaprintexpress.repository;

import java.nio.ByteBuffer;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.dao.TransientDataAccessResourceException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class PaperOperationRepository {
    private final JdbcTemplate jdbc;

    public PaperOperationRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public boolean reserve(int actor, UUID key, String kind, int format, byte[] hash) {
        try {
            jdbc.update("""
                    INSERT INTO paper_write_requests
                    (actor_id, operation_key, operation_kind, request_format, request_hash, created_at)
                    VALUES (?, ?, ?, ?, ?, UTC_TIMESTAMP(6))
                    """, actor, keyBytes(key), kind, format, hash);
            return true;
        } catch (DuplicateKeyException duplicate) {
            // The reservation table has only one unique constraint, its primary key.
            return false;
        }
    }

    public void complete(int actor, UUID key, int paperId, long journalId, SavedResponse response) {
        completeResult(actor, key, paperId, journalId, response);
    }

    public void completeRejected(int actor, UUID key, int paperId, SavedResponse response) {
        completeResult(actor, key, paperId, null, response);
    }

    private void completeResult(int actor, UUID key, int paperId, Long journalId, SavedResponse response) {
        int updated = jdbc.update("""
                UPDATE paper_write_requests
                SET paper_id = ?, journal_id = ?, response_status = ?, response_type = ?, response_body = ?,
                    completed_at = UTC_TIMESTAMP(6)
                WHERE actor_id = ? AND operation_key = ? AND completed_at IS NULL
                """, paperId, journalId, response.status(), response.contentType(), response.body(), actor, keyBytes(key));
        if (updated != 1) {
            throw new TransientDataAccessResourceException("Paper operation reservation could not be completed");
        }
    }

    public CompletedOperation load(int actor, UUID key) {
        return jdbc.queryForObject("""
                SELECT request_format, request_hash, response_status, response_type, response_body
                FROM paper_write_requests
                WHERE actor_id = ? AND operation_key = ? AND completed_at IS NOT NULL
                """, (row, index) -> new CompletedOperation(row.getInt("request_format"), row.getBytes("request_hash"),
                new SavedResponse(row.getInt("response_status"), row.getString("response_type"),
                        row.getBytes("response_body"))), actor, keyBytes(key));
    }

    private static byte[] keyBytes(UUID key) {
        return ByteBuffer.allocate(16).putLong(key.getMostSignificantBits()).putLong(key.getLeastSignificantBits()).array();
    }

    public record SavedResponse(int status, String contentType, byte[] body) {}
    public record CompletedOperation(int format, byte[] hash, SavedResponse response) {}
}
