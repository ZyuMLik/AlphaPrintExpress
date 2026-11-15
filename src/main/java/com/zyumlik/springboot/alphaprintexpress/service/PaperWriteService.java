package com.zyumlik.springboot.alphaprintexpress.service;

import com.zyumlik.springboot.alphaprintexpress.config.PaperWritePolicy;
import com.zyumlik.springboot.alphaprintexpress.dto.PaperFields;
import com.zyumlik.springboot.alphaprintexpress.dto.PaperEditorSnapshot;
import com.zyumlik.springboot.alphaprintexpress.dto.PaperWriteResult;
import com.zyumlik.springboot.alphaprintexpress.model.Office;
import com.zyumlik.springboot.alphaprintexpress.model.Paper;
import com.zyumlik.springboot.alphaprintexpress.repository.OfficeRepository;
import com.zyumlik.springboot.alphaprintexpress.repository.PaperLogsRepository;
import com.zyumlik.springboot.alphaprintexpress.repository.PaperRepository;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import java.time.Instant;
import java.util.Date;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.validation.annotation.Validated;

import static com.zyumlik.springboot.alphaprintexpress.service.PaperWriteException.Reason.*;

@Service
@Validated
@Transactional(timeout = 10)
public class PaperWriteService {
    private final PaperRepository papers;
    private final OfficeRepository offices;
    private final PaperLogsRepository logs;
    private final PaperLogsService journal;
    private final ApplicationEventPublisher events;
    private final PaperWritePolicy policy;

    public PaperWriteService(PaperRepository papers, OfficeRepository offices, PaperLogsRepository logs,
                             PaperLogsService journal, ApplicationEventPublisher events, PaperWritePolicy policy) {
        this.papers = papers;
        this.offices = offices;
        this.logs = logs;
        this.journal = journal;
        this.events = events;
        this.policy = policy;
    }

    @PreAuthorize("hasAuthority('ROLE_ADMIN')")
    public PaperWriteResult create(@NotNull @Valid PaperFields fields, int initialSheets, int delta) {
        policy.requireCreateOrDelete();
        int sheets = applyDelta(initialSheets, delta);
        Office office = office(fields.officeId());
        Instant now = Instant.now();
        Paper paper = new Paper();
        applyFields(paper, fields, sheets, office, now);
        PaperWriteResult after = PaperWriteResult.from(papers.saveAndFlush(paper));
        writeLog(null, after, office, now);
        return after;
    }

    @PreAuthorize("hasAuthority('ROLE_ADMIN')")
    public PaperWriteResult update(@Positive int id, @NotNull @Valid PaperFields fields, int delta) {
        policy.requireLegacyEdit();
        return updateLocked(lockedPaper(id), fields, delta).paper();
    }

    @PreAuthorize("hasAuthority('ROLE_ADMIN')")
    @Transactional(propagation = Propagation.MANDATORY)
    public EditorUpdate updateFromEditor(@Positive int id, long expectedVersion, int delta,
                                          Integer expectedOfficeId, @Valid PaperFields metadata) {
        policy.requireProtectedEdit();
        Paper paper = papers.findByIdForUpdate(id).orElse(null);
        if (paper == null) {
            return new RejectedEdit(EditorRejection.NOT_FOUND, "Позиция бумаги не найдена", null);
        }
        long version = paper.getVersion();
        if (expectedVersion > version || metadata != null && expectedVersion != version) {
            return new RejectedEdit(EditorRejection.PAPER_VERSION_CONFLICT,
                    "Данные бумаги изменились. Загрузите актуальную позицию.", version);
        }
        if (metadata == null && (paper.getOfficePaper() == null
                || !Integer.valueOf(paper.getOfficePaper().getId()).equals(expectedOfficeId))) {
            return new RejectedEdit(EditorRejection.PAPER_OFFICE_CONFLICT,
                    "Филиал бумаги изменился. Проверьте актуальную позицию.", version);
        }
        int sheets;
        try {
            sheets = applyDelta(paper.getSheets(), delta);
        } catch (PaperWriteException error) {
            // Resolve only the stock checks before the first mutation and inside the transaction proxy.
            var reason = switch (error.reason()) {
                case UNTRACKED_STOCK -> EditorRejection.UNTRACKED_STOCK;
                case NEGATIVE_STOCK -> EditorRejection.NEGATIVE_STOCK;
                case STOCK_OVERFLOW -> EditorRejection.STOCK_OVERFLOW;
                default -> throw error;
            };
            return new RejectedEdit(reason, error.getMessage(), null);
        }
        Office office = null;
        if (metadata != null) {
            office = offices.findById(metadata.officeId()).orElse(null);
            if (office == null) {
                return new RejectedEdit(EditorRejection.UNKNOWN_OFFICE, "Филиал не найден", null);
            }
        }
        var update = applyLockedUpdate(paper, metadata, sheets, office);
        return new JournaledEdit(new PaperEditorSnapshot(update.paper(), Long.toString(paper.getVersion())),
                update.journalId());
    }

    private RecordedUpdate updateLocked(Paper paper, PaperFields metadata, int delta) {
        int sheets = applyDelta(paper.getSheets(), delta);
        return applyLockedUpdate(paper, metadata, sheets, office(metadata.officeId()));
    }

    private RecordedUpdate applyLockedUpdate(Paper paper, PaperFields metadata, int sheets, Office office) {
        PaperWriteResult before = PaperWriteResult.from(paper);
        Instant now = Instant.now();
        if (metadata == null) {
            paper.setSheets(sheets);
            paper.setDateOfChanges(Date.from(now));
        } else {
            applyFields(paper, metadata, sheets, office, now);
        }
        papers.flush();
        PaperWriteResult after = PaperWriteResult.from(paper);
        return new RecordedUpdate(after, writeLog(before, after, paper.getOfficePaper(), now));
    }

    @PreAuthorize("hasAuthority('ROLE_SUPER_ADMIN')")
    public void delete(@Positive int id) {
        policy.requireLegacyEdit();
        Paper paper = lockedPaper(id);
        PaperWriteResult before = PaperWriteResult.from(paper);
        Office office = paper.getOfficePaper();
        papers.delete(paper);
        papers.flush();
        writeLog(before, null, office, Instant.now());
    }

    @PreAuthorize("hasAuthority('ROLE_SUPER_ADMIN')")
    @Transactional(propagation = Propagation.MANDATORY)
    public long deleteFromEditor(@Positive int id, long expectedVersion, int expectedOfficeId) {
        policy.requireProtectedEdit();
        Paper paper = lockedPaper(id);
        long version = paper.getVersion();
        if (expectedVersion != version) {
            throw new PaperEditorException(PaperEditorException.Code.PAPER_VERSION_CONFLICT,
                    "Данные бумаги изменились. Загрузите актуальную позицию.", "expectedVersion", version);
        }
        if (paper.getOfficePaper() == null || paper.getOfficePaper().getId() != expectedOfficeId) {
            throw new PaperEditorException(PaperEditorException.Code.PAPER_OFFICE_CONFLICT,
                    "Филиал бумаги изменился. Проверьте актуальную позицию.", "expectedOfficeId", version);
        }
        PaperWriteResult before = PaperWriteResult.from(paper);
        Office office = paper.getOfficePaper();
        papers.delete(paper);
        papers.flush();
        return writeLog(before, null, office, Instant.now());
    }

    private Paper lockedPaper(int id) {
        return papers.findByIdForUpdate(id)
                .orElseThrow(() -> new PaperWriteException(NOT_FOUND, "Позиция бумаги не найдена"));
    }

    private Office office(int id) {
        return offices.findById(id)
                .orElseThrow(() -> new PaperWriteException(UNKNOWN_OFFICE, "Филиал не найден"));
    }

    private static int applyDelta(int sheets, int delta) {
        if (sheets < 0) {
            if (delta != 0) {
                throw new PaperWriteException(UNTRACKED_STOCK, "Для бумаги без учёта допустима только нулевая дельта");
            }
            return sheets;
        }
        long result = (long) sheets + delta;
        if (result < 0) {
            throw new PaperWriteException(NEGATIVE_STOCK, "Недостаточно листов для списания");
        }
        if (result > Integer.MAX_VALUE) {
            throw new PaperWriteException(STOCK_OVERFLOW, "Остаток превышает допустимое количество листов");
        }
        return (int) result;
    }

    private static void applyFields(Paper paper, PaperFields fields, int sheets, Office office, Instant now) {
        paper.setCell(fields.cell());
        paper.setName(fields.name());
        paper.setDensity(fields.density());
        paper.setWidth(fields.width());
        paper.setHeight(fields.height());
        paper.setSheets(sheets);
        paper.setOfficePaper(office);
        paper.setDateOfChanges(Date.from(now));
    }

    private long writeLog(PaperWriteResult before, PaperWriteResult after, Office office, Instant now) {
        var log = logs.save(journal.formationOfPaperLog(before, after, office, now));
        events.publishEvent(new PaperWritten());
        return log.getId();
    }

    public sealed interface EditorUpdate permits JournaledEdit, RejectedEdit {}
    public record JournaledEdit(PaperEditorSnapshot snapshot, long journalId) implements EditorUpdate {}
    public record RejectedEdit(EditorRejection reason, String detail, Long currentVersion) implements EditorUpdate {}
    public enum EditorRejection {
        NEGATIVE_STOCK, UNTRACKED_STOCK, STOCK_OVERFLOW, UNKNOWN_OFFICE,
        PAPER_VERSION_CONFLICT, PAPER_OFFICE_CONFLICT, NOT_FOUND
    }
    private record RecordedUpdate(PaperWriteResult paper, long journalId) {}
    record PaperWritten() {}
}
