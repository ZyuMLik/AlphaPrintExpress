package com.zyumlik.springboot.alphaprintexpress.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zyumlik.springboot.alphaprintexpress.config.MyUserDetails;
import com.zyumlik.springboot.alphaprintexpress.config.PaperWritePolicy;
import com.zyumlik.springboot.alphaprintexpress.dto.PaperEditorSnapshot;
import com.zyumlik.springboot.alphaprintexpress.dto.PaperFields;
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
@PreAuthorize("hasAuthority('ROLE_ADMIN')")
public class PaperEditorService {
    private static final int REQUEST_FORMAT = 1;
    private static final int MAX_RESPONSE_BYTES = 65_535;
    private final PaperRepository papers;
    private final PaperWriteService writer;
    private final PaperOperationRepository operations;
    private final ObjectMapper mapper;
    private final TransactionTemplate transactions;
    private final PaperWritePolicy policy;

    public PaperEditorService(PaperRepository papers, PaperWriteService writer, PaperOperationRepository operations,
                              ObjectMapper mapper, PlatformTransactionManager manager, PaperWritePolicy policy) {
        this.papers = papers;
        this.writer = writer;
        this.operations = operations;
        this.mapper = mapper;
        this.policy = policy;
        transactions = new TransactionTemplate(manager);
        transactions.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        transactions.setTimeout(10);
    }

    @Transactional(readOnly = true)
    public PaperEditorSnapshot get(int paperId) {
        return papers.findById(paperId).map(PaperEditorSnapshot::from).orElseThrow(() ->
                new PaperWriteException(PaperWriteException.Reason.NOT_FOUND, "Позиция бумаги не найдена"));
    }

    public SavedResponse update(int paperId, UUID key, Command command) {
        policy.requireProtectedEdit();
        int actor = actorId();
        byte[] hash = fingerprint(paperId, command);
        SavedResponse fresh = transactions.execute(status -> {
            String kind = command.metadata() == null ? "STOCK" : "UPDATE";
            if (!operations.reserve(actor, key, kind, REQUEST_FORMAT, hash)) {
                status.setRollbackOnly();
                return null;
            }
            var edit = writer.updateFromEditor(paperId, command.expectedVersion(), command.delta(),
                    command.expectedOfficeId(), command.metadata());
            SavedResponse response = new SavedResponse(200, "application/json", encode(edit.snapshot()));
            operations.complete(actor, key, paperId, edit.journalId(), response);
            return response;
        });
        if (fresh != null) {
            return fresh;
        }

        // The losing reservation has already rolled back. Read the winner in a fresh transaction.
        var saved = transactions.execute(status -> operations.load(actor, key));
        if (saved.format() != REQUEST_FORMAT) {
            throw new TransientDataAccessResourceException("Unrecognized paper operation result");
        }
        if (!MessageDigest.isEqual(saved.hash(), hash)) {
            throw new PaperEditorException(PaperEditorException.Code.IDEMPOTENCY_KEY_REUSED,
                    "Ключ уже использован для другой операции.", "Idempotency-Key", null);
        }
        if (saved.response().status() != 200 || saved.response().body() == null
                || !"application/json".equals(saved.response().contentType())) {
            throw new TransientDataAccessResourceException("Incomplete paper operation result");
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

    private byte[] encode(PaperEditorSnapshot snapshot) {
        try {
            byte[] result = mapper.writeValueAsBytes(snapshot);
            if (result.length > MAX_RESPONSE_BYTES) {
                throw new DataIntegrityViolationException("Paper editor response exceeds BLOB capacity");
            }
            return result;
        } catch (JsonProcessingException error) {
            throw new DataIntegrityViolationException("Paper editor response could not be serialized", error);
        }
    }

    private static byte[] fingerprint(int paperId, Command command) {
        var bytes = new ByteArrayOutputStream();
        try (var data = new DataOutputStream(bytes)) {
            data.writeUTF("PAPERS_V2_PUT");
            data.writeInt(REQUEST_FORMAT);
            data.writeInt(paperId);
            data.writeLong(command.expectedVersion());
            data.writeInt(command.delta());
            PaperFields metadata = command.metadata();
            data.writeBoolean(metadata != null);
            if (metadata == null) {
                data.writeInt(command.expectedOfficeId());
            } else {
                data.writeUTF(metadata.cell());
                data.writeUTF(metadata.name());
                data.writeInt(metadata.density());
                data.writeInt(metadata.width());
                data.writeInt(metadata.height());
                data.writeInt(metadata.officeId());
            }
            return MessageDigest.getInstance("SHA-256").digest(bytes.toByteArray());
        } catch (IOException | NoSuchAlgorithmException error) {
            throw new IllegalStateException("Could not fingerprint paper operation", error);
        }
    }

    public record Command(long expectedVersion, int delta, Integer expectedOfficeId, PaperFields metadata) {}
}
