package com.zyumlik.springboot.alphaprintexpress.service;

import com.zyumlik.springboot.alphaprintexpress.config.MyUserDetails;
import com.zyumlik.springboot.alphaprintexpress.dto.PaperEditorSnapshot;
import com.zyumlik.springboot.alphaprintexpress.repository.PaperOperationRepository;
import com.zyumlik.springboot.alphaprintexpress.repository.PaperOperationRepository.SavedResponse;
import com.zyumlik.springboot.alphaprintexpress.repository.PaperRepository;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.TransientDataAccessResourceException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

@Service
@PreAuthorize("hasAuthority('ROLE_SUPER_ADMIN')")
public class PaperDeleteService {
    private static final int REQUEST_FORMAT = 1;
    private final PaperRepository papers;
    private final PaperWriteService writer;
    private final PaperOperationRepository operations;
    private final TransactionTemplate transactions;

    public PaperDeleteService(PaperRepository papers, PaperWriteService writer,
                              PaperOperationRepository operations, PlatformTransactionManager manager) {
        this.papers = papers;
        this.writer = writer;
        this.operations = operations;
        transactions = new TransactionTemplate(manager);
        transactions.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        transactions.setTimeout(10);
    }

    @Transactional(readOnly = true)
    public PaperEditorSnapshot get(int paperId) {
        return papers.findById(paperId).map(PaperEditorSnapshot::from).orElseThrow(() ->
                new PaperWriteException(PaperWriteException.Reason.NOT_FOUND, "Позиция бумаги не найдена"));
    }

    public SavedResponse delete(int paperId, UUID key, long expectedVersion, int expectedOfficeId) {
        int actor = actorId();
        byte[] hash = fingerprint(paperId, expectedVersion, expectedOfficeId);
        SavedResponse fresh = transactions.execute(status -> {
            if (!operations.reserve(actor, key, "DELETE", REQUEST_FORMAT, hash)) {
                status.setRollbackOnly();
                return null;
            }
            long journalId = writer.deleteFromEditor(paperId, expectedVersion, expectedOfficeId);
            SavedResponse response = new SavedResponse(204, "application/json", new byte[0]);
            operations.complete(actor, key, paperId, journalId, response);
            return response;
        });
        if (fresh != null) {
            return fresh;
        }

        var saved = transactions.execute(status -> operations.load(actor, key));
        if (saved.format() != REQUEST_FORMAT) {
            throw new TransientDataAccessResourceException("Unrecognized paper operation result");
        }
        if (!MessageDigest.isEqual(saved.hash(), hash)) {
            throw new PaperEditorException(PaperEditorException.Code.IDEMPOTENCY_KEY_REUSED,
                    "Ключ уже использован для другой операции.", "Idempotency-Key", null);
        }
        if (saved.response().status() != 204 || saved.response().body() == null
                || !"application/json".equals(saved.response().contentType())) {
            throw new TransientDataAccessResourceException("Incomplete paper delete result");
        }
        return saved.response();
    }

    private static int actorId() {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !(authentication.getPrincipal() instanceof MyUserDetails user)
                || user.getAccountId() <= 0) {
            throw new AccessDeniedException("A persistent account is required");
        }
        return user.getAccountId();
    }

    private static byte[] fingerprint(int paperId, long expectedVersion, int expectedOfficeId) {
        var bytes = new ByteArrayOutputStream();
        try (var data = new DataOutputStream(bytes)) {
            data.writeUTF("PAPERS_V2_DELETE");
            data.writeInt(REQUEST_FORMAT);
            data.writeInt(paperId);
            data.writeLong(expectedVersion);
            data.writeInt(expectedOfficeId);
            return MessageDigest.getInstance("SHA-256").digest(bytes.toByteArray());
        } catch (IOException | NoSuchAlgorithmException error) {
            throw new IllegalStateException("Could not fingerprint paper delete operation", error);
        }
    }
}
