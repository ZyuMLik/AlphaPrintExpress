package com.zyumlik.springboot.alphaprintexpress.calculator.v2.application;

import com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.CalculationIssue;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.LaminateSpecification;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.LayoutInput;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.Cutting;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.LayoutEngine;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.PricingEngine;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.OrderCalculator;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.Pricing;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.security.Principal;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;

import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.application.CalculateOrderResult.Reason.*;
import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.CalculationIssue.Code.DOES_NOT_FIT;
import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.CalculationIssue.Code.INVALID_VALUE;
import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.CalculationIssue.Code.NO_AUTOMATIC_SHEET_FITS;
import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.CalculationIssue.Code.MISSING_SETTING;

@Service
public class CalculatorOrderService {
    private static final int DECIMAL_LIMIT = 64;
    private static final int MAX_UNSCALED_BITS = BigInteger.TEN.pow(DECIMAL_LIMIT).bitLength();
    private static final LayoutInput.EdgesMm NO_SEPARATE_RESERVE = equalEdges(BigDecimal.ZERO);

    private final CalculatorTechnologySource technologySource;
    private final TariffSource tariffSource;
    private final CalculatorAccessPolicy accessPolicy;

    public CalculatorOrderService(CalculatorTechnologySource technologySource, TariffSource tariffSource,
                                  CalculatorAccessPolicy accessPolicy) {
        this.technologySource = technologySource;
        this.tariffSource = tariffSource;
        this.accessPolicy = accessPolicy;
    }

    /** The caller supplies the authenticated server principal, or empty for a public request. */
    public CalculateOrderResult calculate(CalculateOrderCommand command, Optional<Principal> principal) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            return rejected(ACTIVE_TRANSACTION, INVALID_VALUE, "transaction");
        }
        if (command == null || principal == null) {
            return rejected(INVALID_INPUT, INVALID_VALUE, command == null ? "command" : "principal");
        }

        List<CalculationIssue> issues = new ArrayList<>();
        if (command.sheet() == null) {
            invalid(issues, "sheet");
        } else {
            command.sheet().ifPresent(value -> validateDimensions(value, "sheet", issues));
        }
        validateDimensions(command.product(), "product", issues);
        int quantity = integer(command.quantity(), "quantity", 1, issues);
        optionalDecimal(command.intervalMm(), "intervalMm", BigDecimal.ZERO, false, issues);
        var validatedPaper = paperPosition(command.paper(), issues);
        var operations = operations(command.operationsPerProduct(), issues);
        int thickness = validateLamination(command.lamination(), issues);
        if (command.chroma() == null) invalid(issues, "chroma");
        if (command.priceList() == null) invalid(issues, "priceList");
        if (command.mode() == null) invalid(issues, "mode");
        if (command.priceBasis() == null) invalid(issues, "priceBasis");
        if (command.productOrientation() == null) invalid(issues, "productOrientation");
        optionalDecimal(command.rollWidthMm(), "rollWidthMm", BigDecimal.ZERO, true, issues);
        optionalDecimal(command.longSheetMultiplier(), "longSheetMultiplier", BigDecimal.ONE, false, issues);
        if (!issues.isEmpty()) {
            return new CalculateOrderResult.Rejected(INVALID_INPUT, issues);
        }

        var requestedOverrides = overrides(command);
        if ((command.mode() == PricingEngine.Mode.STANDARD && !requestedOverrides.isEmpty())
                || !accessPolicy.permitsCalculation(principal, command.mode(), command.priceList(), requestedOverrides)) {
            return rejected(ACCESS_DENIED, INVALID_VALUE, "access");
        }
        if (command.lamination() instanceof CalculateOrderCommand.NoLamination && command.rollWidthMm().isPresent()) {
            return rejected(INVALID_INPUT, INVALID_VALUE, "rollWidthMm");
        }
        if (command.lamination() instanceof CalculateOrderCommand.NoLamination
                && command.priceBasis() == Pricing.PriceBasis.COMMERCIAL) {
            return rejected(INVALID_INPUT, INVALID_VALUE, "priceBasis");
        }

        var technologySnapshot = technologySource.snapshot();
        if (technologySnapshot == null) {
            return rejected(TECHNOLOGY_UNAVAILABLE, MISSING_SETTING, "technology");
        }
        OrderCalculator.Lamination lamination = new OrderCalculator.NoLamination();
        if (!(command.lamination() instanceof CalculateOrderCommand.NoLamination)) {
            var film = resolveFilm(command.lamination(), thickness, technologySnapshot);
            if (film.isEmpty()) {
                if (command.lamination() instanceof CalculateOrderCommand.SpecialFilm special) {
                    var configured = technologySnapshot.specialWidths().keySet().stream()
                            .filter(candidate -> matchesMaterial(candidate, special)).toList();
                    if (!configured.isEmpty()
                            && configured.stream().noneMatch(candidate -> candidate.thicknessMicrons() == thickness)) {
                        return rejected(INVALID_INPUT, INVALID_VALUE, "lamination.thicknessMicrons");
                    }
                }
                return rejected(TECHNOLOGY_UNAVAILABLE, MISSING_SETTING, "lamination.widthPolicy");
            }
            OrderCalculator.RollLamination roll;
            try {
                roll = technologySnapshot.laminationFor(film.orElseThrow(), command.mode(), command.rollWidthMm());
            } catch (IllegalArgumentException unavailableWidth) {
                return rejected(INVALID_INPUT, INVALID_VALUE, "rollWidthMm");
            }
            if (command.priceBasis() == Pricing.PriceBasis.COMMERCIAL
                    && roll.commercialRollWidthMm().isEmpty()) {
                return rejected(INVALID_INPUT, INVALID_VALUE, "priceBasis");
            }
            lamination = roll;
        }

        var paper = validatedPaper.orElseThrow();
        var sheet = command.sheet().map(value -> new LayoutInput.SheetSize(value.widthMm(), value.heightMm()))
                .orElse(technologySnapshot.defaultSheet());
        var product = new LayoutInput.ProductSize(command.product().widthMm(), command.product().heightMm());
        var interval = command.intervalMm().orElseGet(() -> technologySnapshot.intervalFor(product));
        // The compatibility profile owns the empirical deduction. Lamination feed is resolved separately.
        var layoutSettings = new LayoutInput.Settings(
                NO_SEPARATE_RESERVE, equalEdges(technologySnapshot.nominalBleedMm()), NO_SEPARATE_RESERVE,
                interval, Set.of(LayoutInput.Orientation.AS_GIVEN),
                technologySnapshot.productOrientations(command.productOrientation()));
        var initial = new LayoutInput(sheet, product, layoutSettings);
        var ordinary = new SheetSelection(initial, Optional.empty());
        var sra3 = ordinary;
        if (command.sheet().isEmpty()) {
            var cutting = new LayoutEngine(technologySnapshot.compatibilityProfile());
            ordinary = automaticSheet(cutting, initial, Optional.of(technologySnapshot.longSheet()));
            sra3 = technologySnapshot.sra3MaterialNames().isEmpty() ? ordinary : automaticSheet(cutting,
                    new LayoutInput(CalculatorTechnologySnapshot.SRA3_SHEET, product, layoutSettings), Optional.empty());
            if (ordinary.failure().isPresent() && sra3.failure().isPresent()) {
                return ordinary.failure().orElseThrow();
            }
        }
        var settings = technologySnapshot.pricingSettings(command.mode(), command.longSheetMultiplier());
        var prepared = TariffLookup.Query.forPricing(command.priceList(), paper, command.chroma(),
                lamination, operations.keySet(), settings);

        List<CalculationIssue> tariffIssues = new ArrayList<>();
        TariffLookup.Query query;
        if (prepared instanceof TariffLookup.Query ready) {
            query = ready;
        } else {
            // The film alias is missing. Resolve the other selections in the one snapshot for partial results.
            tariffIssues.addAll(((TariffLookup.Unavailable) prepared).outcome().issues());
            query = new TariffLookup.Query(command.priceList(), paper, command.chroma(), Optional.empty(),
                    operations.keySet());
        }
        var ordinarySheet = ordinary;
        var sra3Sheet = sra3;
        var restrictedNames = technologySnapshot.sra3MaterialNames();
        var tariffs = command.sheet().isEmpty()
                ? tariffSource.lookupForPricing(query, name -> name
                        .map(material -> restrictedNames.contains(material) ? sra3Sheet : ordinarySheet)
                        .filter(candidate -> candidate.failure().isEmpty()).isPresent())
                : tariffSource.lookupForPricing(query);
        var catalog = tariffs instanceof TariffLookup.Found found ? Optional.of(found.catalog())
                : ((TariffLookup.Unavailable) tariffs).catalog();
        var profile = catalog.flatMap(rows -> TariffCatalog.paperMaterialName(rows.paper(), paper))
                .map(name -> restrictedNames.contains(name) ? PaperProfile.SRA3 : PaperProfile.ORDINARY)
                .orElse(PaperProfile.UNKNOWN);
        Optional<Pricing.Paper> resolvedPaper;
        if (tariffs instanceof TariffLookup.Found found) {
            resolvedPaper = Optional.of(found.paper());
        } else {
            var unavailable = (TariffLookup.Unavailable) tariffs;
            resolvedPaper = unavailable.paper();
            tariffIssues.addAll(unavailable.outcome().issues());
        }

        if (profile == PaperProfile.UNKNOWN && command.sheet().isEmpty()) {
            if (catalog.isPresent()) {
                // In the committed paper-only snapshot, the remaining sources were intentionally skipped.
                tariffIssues.removeIf(issue -> issue.code() == CalculationIssue.Code.RATE_SOURCE_NOT_LOADED);
            }
            return new CalculateOrderResult.Rejected(PAPER_PROFILE_UNAVAILABLE, tariffIssues);
        }
        var selected = profile == PaperProfile.SRA3 ? sra3 : ordinary;
        if (selected.failure().isPresent()) {
            var failure = selected.failure().orElseThrow();
            var issuesWithPaper = new ArrayList<>(failure.issues());
            tariffIssues.stream().filter(TariffCatalog::isPaperExpectationMismatch).forEach(issuesWithPaper::add);
            return new CalculateOrderResult.Rejected(failure.reason(), issuesWithPaper);
        }
        var layout = selected.layout();
        var technology = technologySnapshot.technologyFor(layout.sheet());
        OrderCalculator.TariffSnapshot tariffSnapshot;
        if (tariffIssues.isEmpty() && tariffs instanceof TariffLookup.Found found) {
            var film = lamination instanceof OrderCalculator.RollLamination roll
                    ? Optional.of(roll.film()) : Optional.<OrderCalculator.Film>empty();
            tariffSnapshot = new OrderCalculator.AvailableTariffs(found.context(), film);
        } else {
            tariffSnapshot = new OrderCalculator.UnavailableTariffs(tariffIssues);
        }
        var request = new OrderCalculator.Request(layout, quantity, paper.key(),
                resolvedPaper.map(Pricing.Paper::nominalDensity), command.chroma(), lamination,
                operations, tariffSnapshot, Optional.empty(), command.priceBasis());
        return new CalculateOrderResult.Calculated(OrderCalculator.forContext(
                technology, technologySnapshot.compatibilityProfile(), settings).calculate(request),
                source(command.sheet()), source(command.intervalMm()),
                profile == PaperProfile.SRA3 && command.sheet().isPresent() && !isSra3(layout.sheet()),
                profile == PaperProfile.UNKNOWN);
    }

    private enum PaperProfile { SRA3, ORDINARY, UNKNOWN }

    private record SheetSelection(LayoutInput layout, Optional<CalculateOrderResult.Rejected> failure) {}

    private static SheetSelection automaticSheet(LayoutEngine cutting, LayoutInput initial,
                                                  Optional<LayoutInput.SheetSize> fallback) {
        var layout = initial;
        var preview = cutting.calculate(new Cutting.Request(layout, OptionalInt.empty()));
        if (doesNotFit(preview) && fallback.isPresent()) {
            layout = new LayoutInput(fallback.orElseThrow(), initial.product(), initial.settings());
            preview = cutting.calculate(new Cutting.Request(layout, OptionalInt.empty()));
        }
        if (preview instanceof Cutting.InvalidInput invalid) {
            return new SheetSelection(layout, Optional.of(new CalculateOrderResult.Rejected(INVALID_INPUT, invalid.issues())));
        }
        if (preview instanceof Cutting.DataUnavailable missing) {
            return new SheetSelection(layout, Optional.of(new CalculateOrderResult.Rejected(TECHNOLOGY_UNAVAILABLE, missing.issues())));
        }
        if (preview instanceof Cutting.Infeasible failed) {
            var parameters = fallback.isEmpty() ? Map.of("paperFormat", "SRA3") : Map.<String, String>of();
            var issues = doesNotFit(failed)
                    ? List.of(new CalculationIssue(NO_AUTOMATIC_SHEET_FITS, Optional.of("product"), parameters))
                    : failed.issues();
            return new SheetSelection(layout, Optional.of(new CalculateOrderResult.Rejected(INVALID_INPUT, issues)));
        }
        return new SheetSelection(layout, Optional.empty());
    }

    private static boolean isSra3(LayoutInput.SheetSize sheet) {
        var sra3 = CalculatorTechnologySnapshot.SRA3_SHEET;
        return sheet.widthMm().min(sheet.heightMm()).compareTo(sra3.widthMm()) == 0
                && sheet.widthMm().max(sheet.heightMm()).compareTo(sra3.heightMm()) == 0;
    }

    private static boolean doesNotFit(Cutting.Result result) {
        return result instanceof Cutting.Infeasible failed
                && failed.issues().stream().allMatch(issue -> issue.code() == DOES_NOT_FIT);
    }

    private static CalculateOrderResult.ParameterSource source(Optional<?> override) {
        return override.isPresent() ? CalculateOrderResult.ParameterSource.MANUAL
                : CalculateOrderResult.ParameterSource.AUTOMATIC;
    }

    private static Set<CalculatorAccessPolicy.ManualOverride> overrides(CalculateOrderCommand command) {
        var overrides = EnumSet.noneOf(CalculatorAccessPolicy.ManualOverride.class);
        if (command.rollWidthMm().isPresent()) overrides.add(CalculatorAccessPolicy.ManualOverride.ROLL_WIDTH);
        if (command.productOrientation().isPresent()) {
            overrides.add(CalculatorAccessPolicy.ManualOverride.PRODUCT_ORIENTATION);
        }
        if (command.longSheetMultiplier().isPresent()) {
            overrides.add(CalculatorAccessPolicy.ManualOverride.LONG_SHEET_MULTIPLIER);
        }
        if (command.sheet().isPresent()) overrides.add(CalculatorAccessPolicy.ManualOverride.SHEET_SIZE);
        if (command.intervalMm().isPresent()) overrides.add(CalculatorAccessPolicy.ManualOverride.CUT_INTERVAL);
        return overrides;
    }

    private static Optional<TariffLookup.PaperPosition> paperPosition(CalculateOrderCommand.PaperSelection selection,
                                                                     List<CalculationIssue> issues) {
        if (selection == null) {
            invalid(issues, "paper");
            return Optional.empty();
        }
        if (selection.expectedName() == null || selection.expectedName().filter(String::isBlank).isPresent()) {
            invalid(issues, "paper.expectedName");
        }
        var density = OptionalInt.empty();
        if (selection.expectedDensityGsm() == null) {
            invalid(issues, "paper.expectedDensityGsm");
        } else if (selection.expectedDensityGsm().isPresent()) {
            int value = integer(selection.expectedDensityGsm().orElseThrow(), "paper.expectedDensityGsm", 1, issues);
            if (value > 0) density = OptionalInt.of(value);
        }
        try {
            return Optional.of(new TariffLookup.PaperPosition(selection.key() == null ? "" : selection.key(),
                    Optional.ofNullable(selection.expectedName()).orElse(Optional.empty()), density));
        } catch (IllegalArgumentException invalidKey) {
            invalid(issues, "paper.key");
            return Optional.empty();
        }
    }

    private static Map<Pricing.Operation, Integer> operations(Map<?, ?> requested, List<CalculationIssue> issues) {
        Map<Pricing.Operation, Integer> counts = new EnumMap<>(Pricing.Operation.class);
        if (requested == null) {
            invalid(issues, "operations");
            return counts;
        }
        for (var entry : requested.entrySet()) {
            if (!(entry.getKey() instanceof Pricing.Operation operation)) {
                invalid(issues, "operations");
                continue;
            }
            var field = "operations." + operation.name();
            var value = entry.getValue() instanceof BigDecimal decimal ? decimal : null;
            int count = integer(value, field, 0, issues);
            if (count > 1 && operation.fixedPerProduct()) {
                invalid(issues, field);
            }
            if (count > 0) counts.put(operation, count);
        }
        return counts;
    }

    private static int validateLamination(CalculateOrderCommand.Lamination choice, List<CalculationIssue> issues) {
        if (choice instanceof CalculateOrderCommand.OrdinaryFilm ordinary) {
            if (ordinary.surface() == null || ordinary.surface() == LaminateSpecification.Surface.UNSPECIFIED) {
                invalid(issues, "lamination.surface");
            }
            int thickness = integer(ordinary.thicknessMicrons(), "lamination.thicknessMicrons", 1, issues);
            if (thickness > 0 && !OrderCalculator.Film.ordinaryThicknessesMicrons().contains(thickness)) {
                invalid(issues, "lamination.thicknessMicrons");
            }
            return thickness;
        }
        if (choice instanceof CalculateOrderCommand.SpecialFilm special) {
            if (special.materialKey() == null || special.materialKey().isBlank()) {
                invalid(issues, "lamination.materialKey");
            }
            return integer(special.thicknessMicrons(), "lamination.thicknessMicrons", 1, issues);
        }
        if (choice == null) invalid(issues, "lamination");
        return 0;
    }

    private static Optional<OrderCalculator.Film> resolveFilm(CalculateOrderCommand.Lamination choice, int thickness,
                                                              CalculatorTechnologySnapshot snapshot) {
        if (choice instanceof CalculateOrderCommand.OrdinaryFilm ordinary) {
            return Optional.of(new OrderCalculator.Film(ordinary.surface(), thickness));
        }
        var special = (CalculateOrderCommand.SpecialFilm) choice;
        var matches = snapshot.specialWidths().keySet().stream()
                .filter(film -> film.thicknessMicrons() == thickness && matchesMaterial(film, special))
                .toList();
        return matches.size() == 1 ? Optional.of(matches.get(0)) : Optional.empty();
    }

    private static boolean matchesMaterial(OrderCalculator.Film candidate, CalculateOrderCommand.SpecialFilm special) {
        return candidate.specialMaterialKey().filter(special.materialKey()::equals).isPresent();
    }

    private static void validateDimensions(CalculateOrderCommand.Dimensions dimensions, String field,
                                           List<CalculationIssue> issues) {
        if (dimensions == null) {
            invalid(issues, field);
            return;
        }
        decimal(dimensions.widthMm(), field + ".widthMm", BigDecimal.ZERO, true, issues);
        decimal(dimensions.heightMm(), field + ".heightMm", BigDecimal.ZERO, true, issues);
    }

    private static void optionalDecimal(Optional<BigDecimal> value, String field, BigDecimal minimum, boolean strict,
                                        List<CalculationIssue> issues) {
        if (value == null) {
            invalid(issues, field);
        } else {
            value.ifPresent(decimal -> decimal(decimal, field, minimum, strict, issues));
        }
    }

    private static int integer(BigDecimal value, String field, int minimum, List<CalculationIssue> issues) {
        if (!decimal(value, field, BigDecimal.valueOf(minimum), false, issues)) {
            return 0;
        }
        try {
            return value.intValueExact();
        } catch (ArithmeticException notAnInt) {
            invalid(issues, field);
            return 0;
        }
    }

    private static boolean decimal(BigDecimal value, String field, BigDecimal minimum, boolean strict,
                                   List<CalculationIssue> issues) {
        if (value == null) {
            invalid(issues, field);
            return false;
        }
        // Check representation before comparison or conversion. Widen the scale before taking its absolute value.
        long scale = value.scale();
        if (Math.abs(scale) > DECIMAL_LIMIT || value.unscaledValue().bitLength() > MAX_UNSCALED_BITS
                || value.precision() > DECIMAL_LIMIT || Math.abs(value.precision() - 1L - scale) > DECIMAL_LIMIT) {
            issues.add(new CalculationIssue(INVALID_VALUE, Optional.of(field),
                    Map.of("reason", "decimalRepresentationLimit", "limit", Integer.toString(DECIMAL_LIMIT))));
            return false;
        }
        int comparison = value.compareTo(minimum);
        if (comparison < 0 || (strict && comparison == 0)) {
            invalid(issues, field);
            return false;
        }
        return true;
    }

    private static LayoutInput.EdgesMm equalEdges(BigDecimal edge) {
        return new LayoutInput.EdgesMm(edge, edge, edge, edge);
    }

    private static void invalid(List<CalculationIssue> issues, String field) {
        issues.add(issue(INVALID_VALUE, field));
    }

    private static CalculateOrderResult.Rejected rejected(CalculateOrderResult.Reason reason, CalculationIssue.Code code,
                                                          String field) {
        return new CalculateOrderResult.Rejected(reason, List.of(issue(code, field)));
    }

    private static CalculationIssue issue(CalculationIssue.Code code, String field) {
        return new CalculationIssue(code, Optional.of(field), Map.of());
    }
}
