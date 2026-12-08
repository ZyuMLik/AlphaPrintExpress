package com.zyumlik.springboot.alphaprintexpress.calculator.v2.data;

import com.zyumlik.springboot.alphaprintexpress.calculator.v2.application.TariffCatalog;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.application.TariffLookup;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.application.TariffSource;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.CalculationIssue;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.Pricing;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.TariffContext;
import com.zyumlik.springboot.alphaprintexpress.repository.PaperPricesRepository;
import com.zyumlik.springboot.alphaprintexpress.repository.PostPrintingProcessingRepository;
import com.zyumlik.springboot.alphaprintexpress.repository.PriceOfLaminationAgencyRepository;
import com.zyumlik.springboot.alphaprintexpress.repository.PriceOfLaminationRepository;
import com.zyumlik.springboot.alphaprintexpress.repository.PriceOfPrintingRepository;
import jakarta.persistence.PersistenceException;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Predicate;

@Component
public class LegacyTariffSource implements TariffSource {
    private final PaperPricesRepository paper;
    private final PriceOfPrintingRepository printing;
    private final PriceOfLaminationRepository standardLamination;
    private final PriceOfLaminationAgencyRepository agencyLamination;
    private final PostPrintingProcessingRepository finishing;
    private final TransactionTemplate transaction;

    public LegacyTariffSource(
            PaperPricesRepository paper,
            PriceOfPrintingRepository printing,
            PriceOfLaminationRepository standardLamination,
            PriceOfLaminationAgencyRepository agencyLamination,
            PostPrintingProcessingRepository finishing,
            PlatformTransactionManager transactionManager) {
        this.paper = paper;
        this.printing = printing;
        this.standardLamination = standardLamination;
        this.agencyLamination = agencyLamination;
        this.finishing = finishing;
        transaction = new TransactionTemplate(transactionManager);
        transaction.setReadOnly(true);
        transaction.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        transaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    public TariffLookup lookup(TariffLookup.Query query) {
        return lookup(query, false, ignored -> true);
    }

    @Override
    public TariffLookup lookupForPricing(TariffLookup.Query query) {
        return lookup(query, true, ignored -> true);
    }

    @Override
    public TariffLookup lookupForPricing(TariffLookup.Query query, Predicate<Optional<String>> needsOtherRates) {
        return lookup(query, true, needsOtherRates);
    }

    private TariffLookup lookup(TariffLookup.Query query, boolean forPricing,
                                Predicate<Optional<String>> needsOtherRates) {
        Objects.requireNonNull(query, "query");
        TariffCatalog catalog;
        try {
            catalog = transaction.execute(status -> readCatalog(query, needsOtherRates));
        } catch (DataAccessException | PersistenceException | TransactionException failure) {
            var issue = new CalculationIssue(CalculationIssue.Code.RATE_READ_FAILED, Optional.of("tariffs"),
                    Map.of("priceList", query.type().name()));
            var outcome = new Pricing.DataUnavailable(List.of(issue), Optional.empty(), Optional.empty());
            return new TariffLookup.Unavailable(outcome, Optional.empty());
        }
        Objects.requireNonNull(catalog, "catalog");
        return forPricing ? catalog.lookupForPricing(query) : catalog.lookup(query);
    }

    private TariffCatalog readCatalog(TariffLookup.Query query, Predicate<Optional<String>> needsOtherRates) {
        var paperRates = paper.findAll().stream().map(row -> LegacyTariffMapper.paper(row, query.type())).toList();
        if (query.paper() instanceof TariffLookup.PaperPosition position
                && !needsOtherRates.test(TariffCatalog.paperMaterialName(paperRates, position))) {
            return new TariffCatalog(query.type(), paperRates, List.of(), List.of(), List.of(), false, false, false);
        }
        boolean loadPrinting = !query.chroma().impressions().isEmpty();
        var printingRates = loadPrinting ? printing.findAll().stream().map(LegacyTariffMapper::printing).toList()
                : List.<TariffCatalog.PrintingRate>of();
        boolean loadLamination = query.film().isPresent();
        boolean loadFinishing = !query.finishing().isEmpty();
        var filmRates = loadLamination ? readLamination(query.type()) : List.<TariffCatalog.FilmRate>of();
        var finishingRates = loadFinishing ? finishing.findAll().stream().map(LegacyTariffMapper::finishing).toList()
                : List.<TariffCatalog.FinishingRate>of();
        return new TariffCatalog(query.type(), paperRates, printingRates, filmRates, finishingRates,
                loadPrinting, loadLamination, loadFinishing);
    }

    private List<TariffCatalog.FilmRate> readLamination(TariffContext.Type type) {
        return switch (type) {
            case STANDARD -> standardLamination.findAll().stream().map(LegacyTariffMapper::standardLamination).toList();
            case AGENCY -> agencyLamination.findAll().stream().map(LegacyTariffMapper::agencyLamination).toList();
        };
    }
}
