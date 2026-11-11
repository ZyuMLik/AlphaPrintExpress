package com.zyumlik.springboot.alphaprintexpress.service;

import com.zyumlik.springboot.alphaprintexpress.dto.PaperWriteResult;
import com.zyumlik.springboot.alphaprintexpress.model.Office;
import com.zyumlik.springboot.alphaprintexpress.model.PaperLogs;
import com.zyumlik.springboot.alphaprintexpress.repository.PaperLogsRepository;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class PaperLogsServiceImpl implements PaperLogsService {
    private static final Logger logger = LoggerFactory.getLogger(PaperLogsServiceImpl.class);
    private static final int LOG_LIMIT = 100;
    private final PaperLogsRepository repository;
    private final TransactionTemplate cleanupTransaction;

    public PaperLogsServiceImpl(PaperLogsRepository repository, PlatformTransactionManager transactions) {
        this.repository = repository;
        cleanupTransaction = new TransactionTemplate(transactions);
        cleanupTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        cleanupTransaction.setTimeout(5);
    }

    @Override
    public List<PaperLogs> getAllPaperLogs() {
        return repository.findAll();
    }

    @Override
    public PaperLogs formationOfPaperLog(PaperWriteResult before, PaperWriteResult after, Office office, Instant time) {
        PaperLogs log = new PaperLogs();
        log.setDateCorrection(Date.from(time));
        log.setOfficePaperLog(office);
        log.setPaperOld(before == null ? "Добавление" : describe(before));
        log.setPaperUpdate(after == null ? "Удаление" : describe(after));
        log.setPaperCorrection(before == null || after == null ? "--" : changes(before, after));
        return log;
    }

    @TransactionalEventListener
    public void trimAfterPaperWrite(PaperWriteService.PaperWritten event) {
        try {
            cleanupTransaction.executeWithoutResult(status -> {
                if (repository.count() > LOG_LIMIT) {
                    repository.findFirstByOrderByIdAsc().ifPresent(repository::delete);
                }
            });
        } catch (RuntimeException ex) {
            logger.warn("Paper was saved, but journal cleanup failed ({})", ex.getClass().getSimpleName());
        }
    }

    private static String describe(PaperWriteResult paper) {
        String unit = paper.name() != null && paper.name().toLowerCase(Locale.ROOT).contains("пластик")
                ? " мкн" : " г/м2";
        String stock = paper.sheets() < 0 ? "Без учёта (" + paper.sheets() + ")" : paper.sheets() + "л.";
        return paper.cell() + ",<br>" + paper.name() + ",<br>" + paper.density() + unit
                + ", " + paper.width() + "х" + paper.height() + " мм, " + stock;
    }

    private static String changes(PaperWriteResult before, PaperWriteResult after) {
        var correction = new StringBuilder();
        if (!Objects.equals(before.cell(), after.cell())) {
            correction.append(before.cell()).append(" -> ").append(after.cell()).append("<br>");
        }
        if (!Objects.equals(before.officePaper(), after.officePaper())) {
            correction.append(officeName(before)).append(" -> ").append(officeName(after)).append("<br>");
        }
        if (!Objects.equals(before.name(), after.name())) {
            correction.append(before.name()).append(" -><br>").append(after.name()).append("<br>");
        }
        if (before.density() != after.density()) {
            correction.append(before.density()).append(" -> ").append(after.density()).append(" г/м2 (мкн)<br>");
        }
        if (before.width() != after.width() || before.height() != after.height()) {
            correction.append(before.width()).append('x').append(before.height()).append(" -> ")
                    .append(after.width()).append('x').append(after.height()).append("<br>");
        }
        long delta = (long) after.sheets() - before.sheets();
        if (delta != 0) {
            correction.append(delta).append(" л");
        }
        return correction.isEmpty() ? "--" : correction.toString();
    }

    private static String officeName(PaperWriteResult paper) {
        return paper.officePaper() == null ? "—" : paper.officePaper().office();
    }
}
