package com.zyumlik.springboot.alphaprintexpress.calculator.v2.data;

import com.zyumlik.springboot.alphaprintexpress.calculator.v2.application.PaperPositionSource;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.application.ReferenceDataUnavailable;
import com.zyumlik.springboot.alphaprintexpress.repository.PaperPricesRepository;
import jakarta.persistence.PersistenceException;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;

@Component
public class LegacyPaperPositionSource implements PaperPositionSource {
    private final PaperPricesRepository repository;
    private final TransactionTemplate transaction;

    public LegacyPaperPositionSource(PaperPricesRepository repository, PlatformTransactionManager transactions) {
        this.repository = repository;
        transaction = new TransactionTemplate(transactions);
        transaction.setReadOnly(true);
        transaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    @Override
    public List<Row> read() {
        try {
            return transaction.execute(status -> repository.findCatalogRows().stream()
                    .map(LegacyPaperPositionSource::detach).toList());
        } catch (DataAccessException | PersistenceException | TransactionException failure) {
            throw new ReferenceDataUnavailable(ReferenceDataUnavailable.Source.PAPER);
        }
    }
    private static Row detach(PaperPricesRepository.CatalogRow row) {
        Integer density = row.getDensityGsm();
        if (density == null) {
            throw new ReferenceDataUnavailable(ReferenceDataUnavailable.Source.PAPER);
        }
        return new Row(row.getId(), row.getName(), density, row.getHistoricalFormatLabel());
    }

}
