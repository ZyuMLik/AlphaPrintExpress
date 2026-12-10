package com.zyumlik.springboot.alphaprintexpress.calculator.v2.config;

import com.zyumlik.springboot.alphaprintexpress.calculator.v2.application.CalculatorTechnologySnapshot;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.LaminateSpecification;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.math.BigDecimal;
import java.util.Map;
import java.util.Set;

@ConfigurationProperties(prefix = "ape.calculator-v2.technology", ignoreUnknownFields = false)
public record CalculatorTechnologyProperties(
        @DefaultValue("324") BigDecimal defaultSheetWidthMm,
        @DefaultValue("487") BigDecimal defaultSheetHeightMm,
        @DefaultValue("324") BigDecimal longSheetWidthMm,
        @DefaultValue("650") BigDecimal longSheetHeightMm,
        @DefaultValue("3") BigDecimal standardCutIntervalMm,
        @DefaultValue("2.5") BigDecimal businessCardCutIntervalMm,
        @DefaultValue("2") BigDecimal nominalBleedMm,
        @DefaultValue("1.10") BigDecimal filmDensityGramsPerCubicCentimetre,
        @DefaultValue("SHORT_EDGE_FIRST") CalculatorTechnologySnapshot.FeedPolicy feedPolicy,
        @DefaultValue("APPROVED") CatalogState catalogState,
        Map<String, MaterialDetails> materialDetails,
        Map<String, String> specialFilmTariffNames,
        @DefaultValue({"Color Copy/Colotech", "С/к плёнка белая и прозрачная", "С/к плёнка мат серебро",
                "Пластик белый Синк", "Пластик прозрачный Кернау"}) Set<String> sra3MaterialNames) {

    private static final Map<String, String> DEFAULT_SPECIAL_FILM_TARIFF_NAMES = Map.of(
            "silk-feel", "Рулонная Silk Feel",
            "silk-feel-ultra-bond", "Рулонная Silk Feel Ultra Bond",
            "holographic", "Рулонная голографическая");

    public CalculatorTechnologyProperties {
        materialDetails = materialDetails == null ? Map.of() : Map.copyOf(materialDetails);
        specialFilmTariffNames = specialFilmTariffNames == null
                ? DEFAULT_SPECIAL_FILM_TARIFF_NAMES : Map.copyOf(specialFilmTariffNames);
        if (filmDensityGramsPerCubicCentimetre == null || filmDensityGramsPerCubicCentimetre.signum() <= 0) {
            throw new IllegalArgumentException("filmDensityGramsPerCubicCentimetre must be positive");
        }
    }

    public enum CatalogState { APPROVED, UNKNOWN, EMPTY }

    public record MaterialDetails(BigDecimal lengthMetres, String manufacturer, String supplier, String nameOrArticle,
                                  BigDecimal arealDensityGsm, LaminateSpecification.DensityStatus densityStatus,
                                  String densitySource) {
        public MaterialDetails {
            if (lengthMetres != null && lengthMetres.signum() <= 0) {
                throw new IllegalArgumentException("A configured roll length must be positive");
            }
            if (arealDensityGsm == null) {
                if (densityStatus != null || densitySource != null) {
                    throw new IllegalArgumentException("A density override requires a value, status and source");
                }
            } else if (arealDensityGsm.signum() <= 0 || densityStatus == null || densitySource == null
                    || densitySource.isBlank()) {
                throw new IllegalArgumentException("A density override requires a positive value, status and source");
            }
            if ((nameOrArticle != null && nameOrArticle.isBlank()) || (manufacturer != null && manufacturer.isBlank())
                    || (supplier != null && supplier.isBlank())) {
                throw new IllegalArgumentException("Configured material metadata must not be blank");
            }
        }
    }
}
