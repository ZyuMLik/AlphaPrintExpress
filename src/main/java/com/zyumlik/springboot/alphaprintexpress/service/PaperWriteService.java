package com.zyumlik.springboot.alphaprintexpress.service;

import com.zyumlik.springboot.alphaprintexpress.dto.PaperFields;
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

    public PaperWriteService(PaperRepository papers, OfficeRepository offices, PaperLogsRepository logs,
                             PaperLogsService journal, ApplicationEventPublisher events) {
        this.papers = papers;
        this.offices = offices;
        this.logs = logs;
        this.journal = journal;
        this.events = events;
    }

    @PreAuthorize("hasAuthority('ROLE_ADMIN')")
    public PaperWriteResult create(@NotNull @Valid PaperFields fields, int initialSheets, int delta) {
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
        Paper paper = lockedPaper(id);
        int sheets = applyDelta(paper.getSheets(), delta);
        PaperWriteResult before = PaperWriteResult.from(paper);
        Office office = office(fields.officeId());
        Instant now = Instant.now();
        applyFields(paper, fields, sheets, office, now);
        papers.flush();
        PaperWriteResult after = PaperWriteResult.from(paper);
        writeLog(before, after, office, now);
        return after;
    }

    @PreAuthorize("hasAuthority('ROLE_SUPER_ADMIN')")
    public void delete(@Positive int id) {
        Paper paper = lockedPaper(id);
        PaperWriteResult before = PaperWriteResult.from(paper);
        Office office = paper.getOfficePaper();
        papers.delete(paper);
        papers.flush();
        writeLog(before, null, office, Instant.now());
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

    private void writeLog(PaperWriteResult before, PaperWriteResult after, Office office, Instant now) {
        logs.save(journal.formationOfPaperLog(before, after, office, now));
        events.publishEvent(new PaperWritten());
    }

    record PaperWritten() {}
}
