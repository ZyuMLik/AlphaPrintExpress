package com.zyumlik.springboot.alphaprintexpress.service.PricesService;

import com.zyumlik.springboot.alphaprintexpress.dto.AgencyLaminationTariffUpdate;
import com.zyumlik.springboot.alphaprintexpress.dto.AgencyLaminationTariffUpdate.Prices;
import java.security.MessageDigest;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.springframework.orm.jpa.JpaTransactionManager;
import org.springframework.stereotype.Service;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import static com.zyumlik.springboot.alphaprintexpress.service.PricesService.AgencyTariffOperationFormat.VERSION;

@Service
public class AgencyTariffOperations {
    public enum State { APPLIED, CONFLICT, CLOSED, FAILED }

    public record Command(UUID id, int actor, UUID accountInstanceUuid, int tariffId, UUID tariffInstanceUuid,
                          AgencyLaminationTariffUpdate body) {}
    public record Result(UUID id, int tariffId, UUID accountInstanceUuid, UUID tariffInstanceUuid, State state,
                         Instant completedAt, String code, Prices pricesAtCompletion) {}
    public record Current(int id, UUID tariffInstanceUuid, String name, int microns, Prices prices) {}
    public record Reply(Result operation, Current current) {}

    public enum Rejection { OPERATION_NOT_FOUND, IDEMPOTENCY_KEY_REUSED }

    public static final class BindingException extends RuntimeException {
        private final Rejection reason;

        BindingException(Rejection reason) {
            super(reason.name());
            this.reason = reason;
        }

        public Rejection reason() { return reason; }
    }

    private final AgencyTariffOperationStore store;
    private final AgencyLaminationTariffEditor editor;
    private final AgencyTariffWriteAccess access;
    private final TransactionTemplate writes;
    private final TransactionTemplate reads;

    AgencyTariffOperations(AgencyTariffOperationStore store, AgencyLaminationTariffEditor editor,
                           AgencyTariffWriteAccess access, JpaTransactionManager transactionManager) {
        this.store = store;
        this.editor = editor;
        this.access = access;
        writes = new TransactionTemplate(transactionManager);
        writes.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        reads = new TransactionTemplate(transactionManager);
        reads.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        reads.setReadOnly(true);
    }

    public Reply execute(Command command, boolean reconcile) {
        byte[] hash = AgencyTariffOperationFormat.fingerprint(command.actor(), command.accountInstanceUuid(),
                command.tariffId(), command.tariffInstanceUuid(), command.body());
        Result result = writes.execute(status -> {
            access.requireOpen();
            if (!store.reserve(command, hash)) {
                status.setRollbackOnly();
                return null;
            }
            Result outcome = reconcile ? result(command, State.CLOSED, "OPERATION_CLOSED", null) : apply(command);
            store.complete(outcome);
            return outcome;
        });
        if (result == null) {
            result = reads.execute(status -> replay(command, hash, store.load(command)));
        }
        // A failure here does not undo the committed operation. The caller must reconcile it.
        Current current = reads.execute(status -> store.current(command));
        return new Reply(result, current);
    }

    private Result apply(Command command) {
        var outcome = editor.update(command.tariffId(), command.tariffInstanceUuid(), command.body());
        if (outcome == null) return result(command, State.FAILED, "AGENCY_LAMINATION_INSTANCE_GONE", null);
        if (outcome.conflict()) return result(command, State.CONFLICT, "AGENCY_LAMINATION_CONFLICT", outcome.prices());
        editor.flush();
        return result(command, State.APPLIED, null, outcome.prices());
    }

    private static Result result(Command command, State state, String code, Prices prices) {
        return new Result(command.id(), command.tariffId(), command.accountInstanceUuid(), command.tariffInstanceUuid(),
                state, Instant.now().truncatedTo(ChronoUnit.MICROS), code, prices);
    }

    private static Result replay(Command command, byte[] hash, AgencyTariffOperationStore.Stored saved) {
        if (command.actor() != saved.actor() || command.tariffId() != saved.tariffId()
                || !command.accountInstanceUuid().equals(AgencyTariffOperationFormat.uuid(saved.account()))
                || !command.tariffInstanceUuid().equals(AgencyTariffOperationFormat.uuid(saved.instance()))) {
            throw new BindingException(Rejection.OPERATION_NOT_FOUND);
        }
        if (saved.requestFormat() != VERSION || saved.resultFormat() != VERSION || saved.completedAt() == null
                || saved.hash() == null || saved.hash().length != 32) {
            throw new IllegalStateException("Unsupported or incomplete operation record");
        }
        if (!MessageDigest.isEqual(hash, saved.hash())) throw new BindingException(Rejection.IDEMPOTENCY_KEY_REUSED);
        State state;
        try {
            state = State.valueOf(saved.state());
        } catch (IllegalArgumentException | NullPointerException malformedState) {
            throw new IllegalStateException("Unknown stored operation state", malformedState);
        }
        Prices prices = saved.body() == null ? null : AgencyTariffOperationFormat.prices(saved.body());
        boolean valid = switch (state) {
            case APPLIED -> command.body().updated().equals(prices) && saved.code() == null;
            case CONFLICT -> prices != null && !prices.equals(command.body().original())
                    && "AGENCY_LAMINATION_CONFLICT".equals(saved.code());
            case CLOSED -> prices == null && "OPERATION_CLOSED".equals(saved.code());
            case FAILED -> prices == null && ("AGENCY_LAMINATION_INSTANCE_GONE".equals(saved.code())
                    || "AGENCY_LAMINATION_NOT_FOUND".equals(saved.code()));
        };
        if (!valid) throw new IllegalStateException("Invalid terminal operation record");
        return new Result(command.id(), command.tariffId(), command.accountInstanceUuid(), command.tariffInstanceUuid(),
                state, saved.completedAt().toInstant(ZoneOffset.UTC), saved.code(), prices);
    }
}
