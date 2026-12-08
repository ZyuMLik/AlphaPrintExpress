package com.zyumlik.springboot.alphaprintexpress.calculator.v2.application;

import com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.CompatibilityProfile;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.LayoutInput;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.OrderCalculator;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.PricingEngine;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.ProductionPlanner;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.LayoutInput.Orientation.AS_GIVEN;
import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.LayoutInput.Orientation.ROTATED_90;

public record CalculatorTechnologySnapshot(
        CompatibilityProfile compatibilityProfile,
        LayoutInput.SheetSize defaultSheet,
        LayoutInput.SheetSize longSheet,
        BigDecimal standardCutIntervalMm,
        BigDecimal businessCardCutIntervalMm,
        BigDecimal nominalBleedMm,
        FeedPolicy feedPolicy,
        Optional<List<ProductionPlanner.AvailableRoll>> rollCatalog,
        Map<OrderCalculator.Film, OrderCalculator.RollWidths> specialWidths,
        PricingEngine.LongSheetProfile longSheetProfile,
        Map<OrderCalculator.Film, String> specialFilmTariffNames,
        Map<OrderCalculator.Film, String> specialFilmDisplayNames,
        Set<String> sra3MaterialNames) {

    public static final LayoutInput.SheetSize SRA3_SHEET =
            new LayoutInput.SheetSize(BigDecimal.valueOf(320), BigDecimal.valueOf(450));

    public CalculatorTechnologySnapshot(CompatibilityProfile compatibilityProfile, LayoutInput.SheetSize defaultSheet,
            LayoutInput.SheetSize longSheet, BigDecimal standardCutIntervalMm, BigDecimal businessCardCutIntervalMm,
            BigDecimal nominalBleedMm, FeedPolicy feedPolicy, Optional<List<ProductionPlanner.AvailableRoll>> rollCatalog,
            Map<OrderCalculator.Film, OrderCalculator.RollWidths> specialWidths, PricingEngine.LongSheetProfile longSheetProfile,
            Map<OrderCalculator.Film, String> specialFilmTariffNames,
            Map<OrderCalculator.Film, String> specialFilmDisplayNames) {
        this(compatibilityProfile, defaultSheet, longSheet, standardCutIntervalMm, businessCardCutIntervalMm,
                nominalBleedMm, feedPolicy, rollCatalog, specialWidths, longSheetProfile, specialFilmTariffNames,
                specialFilmDisplayNames, Set.of());
    }

    public CalculatorTechnologySnapshot {
        Objects.requireNonNull(compatibilityProfile, "compatibilityProfile");
        Objects.requireNonNull(defaultSheet, "defaultSheet");
        Objects.requireNonNull(longSheet, "longSheet");
        Objects.requireNonNull(feedPolicy, "feedPolicy");
        Objects.requireNonNull(longSheetProfile, "longSheetProfile");
        requireNonNegative(standardCutIntervalMm, "standardCutIntervalMm");
        requireNonNegative(businessCardCutIntervalMm, "businessCardCutIntervalMm");
        requireNonNegative(nominalBleedMm, "nominalBleedMm");
        sra3MaterialNames = Set.copyOf(sra3MaterialNames);
        if (sra3MaterialNames.stream().anyMatch(String::isBlank)) {
            throw new IllegalArgumentException("SRA3 material names must not be blank");
        }
        rollCatalog = rollCatalog.map(List::copyOf);
        specialWidths = Map.copyOf(specialWidths);
        specialFilmTariffNames = Map.copyOf(specialFilmTariffNames);
        specialFilmDisplayNames = Map.copyOf(specialFilmDisplayNames);
        if (!specialWidths.keySet().containsAll(specialFilmDisplayNames.keySet())
                || specialFilmDisplayNames.values().stream().anyMatch(String::isBlank)) {
            throw new IllegalArgumentException("Display names must refer to configured special films");
        }
        if (specialWidths.keySet().stream().anyMatch(film -> film.specialMaterialKey().isEmpty())
                || !specialWidths.keySet().containsAll(specialFilmTariffNames.keySet())
                || specialFilmTariffNames.values().stream().anyMatch(String::isBlank)) {
            throw new IllegalArgumentException("Special tariff mappings must name configured special films");
        }
    }

    public BigDecimal intervalFor(LayoutInput.ProductSize product) {
        var shortSide = product.widthMm().min(product.heightMm());
        var longSide = product.widthMm().max(product.heightMm());
        return shortSide.compareTo(BigDecimal.valueOf(50)) == 0 && longSide.compareTo(BigDecimal.valueOf(90)) == 0
                ? businessCardCutIntervalMm : standardCutIntervalMm;
    }

    /** Resolve once per physical sheet, then share this Technology instance between both variants. */
    public ProductionPlanner.Technology technologyFor(LayoutInput.SheetSize sheet) {
        return new ProductionPlanner.Technology(Optional.of(List.of(feedPolicy.orientationFor(sheet))),
                rollCatalog, specialWidths);
    }

    /** The optional constraint has already passed the Pro access and mode checks. */
    public Set<LayoutInput.Orientation> productOrientations(Optional<LayoutInput.Orientation> forced) {
        return forced.map(Set::of).orElse(Set.of(AS_GIVEN, ROTATED_90));
    }

    /** Resolves the width after the server authorizes the mode and any requested override. */
    public OrderCalculator.RollLamination laminationFor(OrderCalculator.Film film, PricingEngine.Mode mode,
                                                        Optional<BigDecimal> requestedWidthMm) {
        Objects.requireNonNull(mode, "mode");
        if (mode == PricingEngine.Mode.STANDARD && requestedWidthMm.isPresent()) {
            throw new IllegalArgumentException("Only Pro may request a roll width");
        }
        var widths = film.specialMaterialKey().isPresent() ? specialWidths.get(film) : film.ordinaryWidths(requestedWidthMm);
        if (widths == null) {
            throw new IllegalArgumentException("No approved width policy for the requested special film");
        }
        return new OrderCalculator.RollLamination(film, requestedWidthMm, Optional.empty(), widths);
    }

    public PricingEngine.Settings pricingSettings(PricingEngine.Mode mode, Optional<BigDecimal> fixedMultiplier) {
        return new PricingEngine.Settings(mode, longSheetProfile, fixedMultiplier, specialFilmTariffNames);
    }

    public enum FeedPolicy {
        SHORT_EDGE_FIRST, LONG_EDGE_FIRST;

        LayoutInput.Orientation orientationFor(LayoutInput.SheetSize sheet) {
            int comparison = sheet.widthMm().compareTo(sheet.heightMm());
            if (comparison == 0) {
                return AS_GIVEN;
            }
            boolean given = this == SHORT_EDGE_FIRST ? comparison < 0 : comparison > 0;
            return given ? AS_GIVEN : ROTATED_90;
        }
    }

    private static void requireNonNegative(BigDecimal value, String field) {
        if (Objects.requireNonNull(value, field).signum() < 0) {
            throw new IllegalArgumentException(field + " must be non-negative");
        }
    }
}
