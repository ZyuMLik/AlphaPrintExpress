package com.zyumlik.springboot.alphaprintexpress.service.PricesService;

import com.zyumlik.springboot.alphaprintexpress.dto.AgencyLaminationTariffUpdate;
import com.zyumlik.springboot.alphaprintexpress.dto.AgencyLaminationTariffUpdate.Prices;
import com.zyumlik.springboot.alphaprintexpress.model.PriceOfLaminationAgency;
import com.zyumlik.springboot.alphaprintexpress.repository.PriceOfLaminationAgencyRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

@Service
public class AgencyLaminationTariffEditor {
    private final PriceOfLaminationAgencyRepository repository;

    public AgencyLaminationTariffEditor(PriceOfLaminationAgencyRepository repository) {
        this.repository = repository;
    }

    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
    public Outcome update(int id, UUID instance, AgencyLaminationTariffUpdate update) {
        return repository.findByIdForUpdate(id)
                .filter(row -> instance.equals(row.getTariffInstanceUuid()))
                .map(row -> updateLockedRow(row, update)).orElse(null);
    }

    public void flush() {
        repository.flush();
    }

    private static Outcome updateLockedRow(PriceOfLaminationAgency row, AgencyLaminationTariffUpdate update) {
        var current = new Prices(row.getCirculationUpTo1(), row.getCirculationUpTo10(),
                row.getCirculationUpTo25(), row.getCirculationUpTo50(), row.getCirculationUpTo100(),
                row.getCirculationUpTo250(), row.getCirculationUpTo500());
        if (!current.equals(update.original())) {
            return new Outcome(true, current);
        }

        Prices updated = update.updated();
        row.setCirculationUpTo1(updated.from1());
        row.setCirculationUpTo10(updated.from10());
        row.setCirculationUpTo25(updated.from25());
        row.setCirculationUpTo50(updated.from50());
        row.setCirculationUpTo100(updated.from100());
        row.setCirculationUpTo250(updated.from250());
        row.setCirculationUpTo500(updated.from500());
        return new Outcome(false, updated);
    }

    public record Outcome(boolean conflict, Prices prices) {
    }
}
