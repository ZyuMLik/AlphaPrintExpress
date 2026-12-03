package com.zyumlik.springboot.alphaprintexpress.calculator.v2.web;

import com.zyumlik.springboot.alphaprintexpress.calculator.v2.application.CalculatorAccessPolicy;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.application.CalculatorTechnologySnapshot;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.LaminateSpecification;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.LayoutInput;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.OrderCalculator;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.Pricing;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.PricingEngine;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.RollLaminationEngine;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.RollCatalogConsistency;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.web.CalculationRequestDto.Chroma;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.web.CalculationRequestDto.Mode;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.web.CalculationRequestDto.Operation;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.web.CalculationRequestDto.Orientation;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.web.CalculationRequestDto.PriceList;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.web.CalculationRequestDto.Surface;

import java.math.BigDecimal;
import java.security.Principal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.TreeSet;
import java.util.stream.Collectors;

import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.web.CapabilitiesDto.*;

final class CapabilitiesMapper {
    CapabilitiesDto map(CalculatorTechnologySnapshot snapshot, CalculatorAccessPolicy policy, Optional<Principal> principal) {
        var modes = new ArrayList<ModeOption>();
        modes.add(new ModeOption(Mode.STANDARD, List.of()));
        boolean pro = policy.permits(principal, CalculatorAccessPolicy.Action.PRO_MODE);
        var overrides = pro ? Arrays.stream(CalculatorAccessPolicy.ManualOverride.values())
                .filter(action -> policy.permitsOverride(principal, PricingEngine.Mode.PRO, action))
                .map(CapabilitiesMapper::field).toList() : List.<OverrideField>of();
        if (pro) {
            modes.add(new ModeOption(Mode.PRO, overrides));
        }
        var priceLists = policy.permits(principal, CalculatorAccessPolicy.Action.AGENCY_PRICE_LIST)
                ? List.of(PriceList.STANDARD, PriceList.AGENCY) : List.of(PriceList.STANDARD);
        var chroma = Arrays.stream(Chroma.values())
                .map(code -> new ChromaOption(code, code == Chroma.NO_PRINTING ? "Без печати" : code.wireValue())).toList();
        var sheet = snapshot.defaultSheet();
        var longSheetSize = snapshot.longSheet();
        var orientations = snapshot.productOrientations(Optional.empty());
        var defaults = new Defaults(new CalculationResponseDto.Dimensions(decimal(sheet.widthMm()), decimal(sheet.heightMm())),
                new CalculationResponseDto.Dimensions(decimal(longSheetSize.widthMm()), decimal(longSheetSize.heightMm())),
                SheetSelectionPolicy.PRIMARY_THEN_LONG_IF_DOES_NOT_FIT, decimal(snapshot.standardCutIntervalMm()), decimal(snapshot.businessCardCutIntervalMm()),
                decimal(snapshot.nominalBleedMm()), FeedPolicy.valueOf(snapshot.feedPolicy().name()),
                Arrays.stream(LayoutInput.Orientation.values()).filter(orientations::contains)
                        .map(value -> Orientation.valueOf(value.name())).toList(), OverrideDefault.AUTOMATIC, null);
        var profile = snapshot.longSheetProfile();
        var longSheet = new LongSheetPolicy(decimal(profile.thresholdMm()), profile.smallRunMaximumSheets(),
                decimal(profile.smallRunMultiplier()), decimal(profile.largeRunMultiplier()));
        return new CapabilitiesDto(modes, priceLists, chroma, defaults, longSheet,
                lamination(snapshot, overrides.contains(OverrideField.rollWidthMm)),
                Arrays.stream(Pricing.Operation.values()).map(CapabilitiesMapper::finishing).toList());
    }

    private static Lamination lamination(CalculatorTechnologySnapshot snapshot, boolean manualWidth) {
        var catalog = snapshot.rollCatalog();
        if (catalog.isEmpty()) {
            return new Lamination(RollCatalogStatus.UNKNOWN, RollLaminationEngine.SIDES, List.of(), List.of());
        }
        var rows = catalog.orElseThrow();
        if (rows.isEmpty()) {
            return new Lamination(RollCatalogStatus.EMPTY, RollLaminationEngine.SIDES, List.of(), List.of());
        }

        var checked = RollCatalogConsistency.inspect(rows);
        var physical = checked.agreedRolls().stream().map(row -> row.material()).toList();
        var status = checked.hasConflicts() ? RollCatalogStatus.CONFLICTING : RollCatalogStatus.AVAILABLE;

        // Special keys come from the snapshot's public film selections, never from internal articles or tariff names.
        var specialKeys = snapshot.specialWidths().keySet().stream()
                .flatMap(film -> film.specialMaterialKey().stream()).collect(Collectors.toUnmodifiableSet());
        var ordinary = new ArrayList<OrdinaryFilm>();
        for (var surface : Surface.values()) {
            for (int thickness : OrderCalculator.Film.ordinaryThicknessesMicrons()) {
                var film = new OrderCalculator.Film(LaminateSpecification.Surface.valueOf(surface.name()), thickness);
                var allowed = film.ordinaryProductionWidthsMm();
                var widths = new TreeSet<BigDecimal>();
                physical.stream().filter(material -> material.surface() == film.surface()
                                && material.roll().thicknessMicrons() == thickness
                                && !specialKeys.contains(material.roll().materialKey()))
                        .map(material -> material.roll().widthMm())
                        .filter(width -> allowed.stream().anyMatch(approved -> approved.compareTo(width) == 0))
                        .forEach(widths::add);
                if (widths.isEmpty()) {
                    continue;
                }
                var policy = film.ordinaryWidths(Optional.empty());
                var standardBasis = policy.baseMm();
                ordinary.add(new OrdinaryFilm(surface, thickness, widths.stream().map(CapabilitiesMapper::decimal).toList(),
                        decimal(standardBasis), decimal(policy.productionMm()), widths.contains(policy.productionMm()),
                        manualWidth && standardBasis.compareTo(policy.productionMm()) != 0 ? decimal(standardBasis) : null));
            }
        }
        var special = snapshot.specialWidths().entrySet().stream().flatMap(entry -> {
            var film = entry.getKey();
            var key = film.specialMaterialKey().orElseThrow();
            var productionWidth = entry.getValue().productionMm();
            return physical.stream().filter(material -> material.surface() == film.surface()
                            && material.roll().thicknessMicrons() == film.thicknessMicrons()
                            && material.roll().materialKey().equals(key)
                            && material.roll().widthMm().compareTo(productionWidth) == 0)
                    .map(material -> new SpecialFilm(key, snapshot.specialFilmDisplayNames().getOrDefault(film, key),
                            film.thicknessMicrons(), decimal(material.roll().widthMm()),
                            snapshot.specialFilmTariffNames().containsKey(film) ? TariffMappingStatus.CONFIGURED
                                    : TariffMappingStatus.NOT_CONFIGURED));
        }).distinct().sorted(Comparator.comparing(SpecialFilm::materialKey).thenComparingInt(SpecialFilm::thicknessMicrons)
                .thenComparing(SpecialFilm::physicalWidthMm).thenComparing(SpecialFilm::name)
                .thenComparing(SpecialFilm::tariffMappingStatus)).toList();
        return new Lamination(status, RollLaminationEngine.SIDES, ordinary, special);
    }

    private static OverrideField field(CalculatorAccessPolicy.ManualOverride override) {
        return switch (override) {
            case ROLL_WIDTH -> OverrideField.rollWidthMm;
            case PRODUCT_ORIENTATION -> OverrideField.productOrientation;
            case LONG_SHEET_MULTIPLIER -> OverrideField.longSheetMultiplier;
            case SHEET_SIZE -> OverrideField.sheetMm;
            case CUT_INTERVAL -> OverrideField.intervalMm;
        };
    }

    private static FinishingOption finishing(Pricing.Operation operation) {
        var code = Operation.valueOf(operation.name());
        var kind = operation.fixedPerProduct() ? QuantityKind.BINARY : QuantityKind.NON_NEGATIVE_INTEGER;
        return switch (operation) {
            case CUTTING -> new FinishingOption(code, "Резка", kind, "на изделие");
            case ROUND_CORNERS -> new FinishingOption(code, "Скругление углов", kind, "на изделие");
            case BADGE_HOLE -> new FinishingOption(code, "Отверстие под бейдж", kind, "на изделие");
            case CREASING -> new FinishingOption(code, "Биговка", kind, "линий на изделие");
            case FOLDING -> new FinishingOption(code, "Фальцовка", kind, "сгибов на изделие");
            case PERFORATION -> new FinishingOption(code, "Перфорация", kind, "линий на изделие");
            case DRILLING -> new FinishingOption(code, "Сверление", kind, "отверстий на изделие");
        };
    }

    private static String decimal(BigDecimal value) {
        return value.stripTrailingZeros().toPlainString();
    }
}
