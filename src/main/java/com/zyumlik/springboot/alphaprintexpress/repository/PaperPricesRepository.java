package com.zyumlik.springboot.alphaprintexpress.repository;

import com.zyumlik.springboot.alphaprintexpress.model.PaperPrices;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.List;

public interface PaperPricesRepository extends JpaRepository<PaperPrices, Integer> {
    @Query("""
            select p.id as id, p.name as name, p.density as densityGsm, p.format as historicalFormatLabel
            from PaperPrices p
            """)
    List<CatalogRow> findCatalogRows();

    interface CatalogRow {
        int getId();
        String getName();
        Integer getDensityGsm();
        String getHistoricalFormatLabel();
    }
}
