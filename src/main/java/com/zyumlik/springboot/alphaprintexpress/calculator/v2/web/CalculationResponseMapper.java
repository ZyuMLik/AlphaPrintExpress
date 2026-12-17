package com.zyumlik.springboot.alphaprintexpress.calculator.v2.web;

import com.zyumlik.springboot.alphaprintexpress.calculator.v2.application.CalculateOrderResult;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.FinishedOrderMass;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.FullYield.Calculated;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.FullYield.Outcome;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.FullYield.Unavailable;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.LayoutInput;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.OrderCalculator;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.Pricing;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.PricingEngine;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.ProductionPlanner;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.web.CalculationRequestDto.Operation;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.web.CalculationRequestDto.Orientation;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.web.CalculationRequestDto.PriceBasis;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.web.CalculationResponseDto.*;
import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.web.DiagnosticDto.Level.ERROR;
import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.web.DiagnosticDto.Level.WARNING;
import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.web.DiagnosticDto.Stage.*;

public final class CalculationResponseMapper {
    public CalculationResponseDto map(CalculateOrderResult.Calculated calculated) {
        var result = calculated.result();
        var request = result.request();
        var input = request.layout();
        var order = new Order(OrderStatus.CALCULATED,
                dimensions(input.product().widthMm(), input.product().heightMm()),
                dimensions(input.sheet().widthMm(), input.sheet().heightMm()), request.quantity(),
                CalculationRequestDto.Chroma.valueOf(request.chroma().name()), decimal(input.settings().cutMarkIntervalMm()),
                ParameterSource.valueOf(calculated.sheetSource().name()),
                ParameterSource.valueOf(calculated.intervalSource().name()), Currency.RUB, LengthUnit.MM, MassUnit.G);

        var fullYield = result.fullYield().map(value -> fullYield(value.outcome(),
                request.lamination() instanceof OrderCalculator.NoLamination)).orElse(null);
        var production = branch(result.production(), PriceBasis.PRODUCTION, fullYield);
        var commercial = result.commercial().map(variant -> branch(variant, PriceBasis.COMMERCIAL, null))
                .orElseGet(() -> new Branch(PriceBasis.COMMERCIAL, PlanStatus.NOT_APPLICABLE,
                        null, null, unavailable(List.of()), List.of()));

        var productionTotals = result.withPriceBasis(Pricing.PriceBasis.PRODUCTION).selectedTotals();
        var commercialTotals = result.commercial()
                .flatMap(ignored -> result.withPriceBasis(Pricing.PriceBasis.COMMERCIAL).selectedTotals());
        var basis = PriceBasis.valueOf(request.requestedPriceBasis().name());
        var selected = basis == PriceBasis.PRODUCTION ? productionTotals : commercialTotals;
        var selection = new PriceSelection(basis, productionTotals.isPresent(), commercialTotals.isPresent(),
                selected.map(totals -> decimal(totals.totalRubles())).orElse(null));

        var diagnostics = new ArrayList<DiagnosticDto>();
        if (calculated.paperProfileUnknown()) diagnostics.add(DiagnosticMapper.paperProfileUnavailable(WARNING));
        if (calculated.sra3SheetOverride()) diagnostics.add(DiagnosticMapper.sra3SheetOverride());
        result.rollWidthWarning().map(DiagnosticMapper::rollWarning).ifPresent(diagnostics::add);
        // When neither branch has a plan, no pricing outcome carries the snapshot's known failures.
        if (production.status() != PlanStatus.PLANNED && commercial.status() != PlanStatus.PLANNED
                && request.tariffs() instanceof OrderCalculator.UnavailableTariffs tariffs) {
            diagnostics.addAll(DiagnosticMapper.failure(tariffs.issues(), "DATA_UNAVAILABLE", PRICING, null));
        }
        return new CalculationResponseDto(order, production, commercial, selection,
                mass(result.mass(), request.lamination() instanceof OrderCalculator.NoLamination), diagnostics);
    }

    private static FullYield fullYield(Outcome outcome, boolean unlaminated) {
        if (outcome instanceof Calculated quote) {
            return new FullYield(FullYieldStatus.CALCULATED, quote.quantity(), quote.additionalQuantity(),
                    price(quote.production().price(), PriceBasis.PRODUCTION), mass(quote.mass(), unlaminated), List.of());
        }
        var failure = (Unavailable) outcome;
        return new FullYield(FullYieldStatus.UNAVAILABLE, null, null, null, null,
                List.of(DiagnosticMapper.fullYieldUnavailable(failure)));
    }

    private static Branch branch(OrderCalculator.Variant variant, PriceBasis basis, FullYield fullYield) {
        if (variant instanceof OrderCalculator.NoPlan failed) {
            return new Branch(basis, PlanStatus.NO_PLAN, null, null, unavailable(List.of()),
                    DiagnosticMapper.failure(failed.issues(), failed.failureKind()
                            .map(ProductionPlanner.FailureKind::name).orElse(null), PLANNING, basis));
        }
        var planned = (OrderCalculator.Planned) variant;
        var plan = planned.plan();
        var grid = plan.layout();
        var layout = new Layout(CoordinateSystem.PHYSICAL_SHEET, decimal(grid.firstProductXMm()),
                decimal(grid.firstProductYMm()), decimal(grid.columnStepMm()), decimal(grid.rowStepMm()),
                grid.columns(), grid.rows(), Long.toString(grid.capacity()), plan.requiredSheets(),
                orientation(grid.productOrientation()), orientation(grid.feedOrientation()));
        var lamination = plan.lamination().map(pass -> {
            var band = pass.band();
            var axis = pass.feedOrientation() == LayoutInput.Orientation.AS_GIVEN ? SheetAxis.X : SheetAxis.Y;
            return new Lamination(orientation(pass.feedOrientation()), decimal(pass.roll().widthMm()),
                    new CoverageBand(axis, decimal(band.startMm()), decimal(band.widthMm())));
        }).orElse(null);
        return new Branch(basis, PlanStatus.PLANNED, layout, lamination, price(planned.price(), basis),
                DiagnosticMapper.issues(planned.warnings(), WARNING, PLANNING, basis), fullYield);
    }

    private static Price price(OrderCalculator.Price price, PriceBasis basis) {
        if (price instanceof OrderCalculator.Unpriced unpriced) {
            return unavailable(DiagnosticMapper.failure(unpriced.issues(),
                    unpriced.failureKind().map(PricingEngine.Failure::name).orElse(null), PRICING, basis));
        }
        var priced = (OrderCalculator.Priced) price;
        return priced.breakdown()
                .map(breakdown -> new Price(PriceStatus.AVAILABLE, details(breakdown, priced.totals()), List.of()))
                .orElseGet(() -> unavailable(DiagnosticMapper.failure(List.of(), "DATA_UNAVAILABLE", PRICING, basis)));
    }

    private static PriceDetails details(PricingEngine.Breakdown breakdown, Pricing.PriceTotals totals) {
        var printing = new EnumMap<PrintSide, Integer>(PrintSide.class);
        breakdown.printingTiers().forEach((side, tier) -> printing.put(PrintSide.valueOf(side.name()), tier.minimumSheets()));
        var finishing = new EnumMap<Operation, String>(Operation.class);
        breakdown.finishingRubles().forEach((operation, amount) -> finishing.put(Operation.valueOf(operation.name()), decimal(amount)));
        return new PriceDetails(printing, breakdown.laminationTier().map(tier -> tier.minimumSheets()).orElse(null),
                decimal(breakdown.longSheetMultiplier()), decimal(breakdown.paperRubles()), decimal(breakdown.printingRubles()),
                decimal(breakdown.laminationRubles()), finishing, decimal(totals.rawTotalRubles()),
                decimal(totals.pricePerProductRubles()), decimal(totals.totalRubles()));
    }

    private static Mass mass(FinishedOrderMass.Result mass, boolean unlaminated) {
        if (mass instanceof FinishedOrderMass.Calculated calculated) {
            return new Mass(measurement(calculated.paper()), measurement(calculated.laminate()),
                    measurement(calculated.total()), List.of());
        }
        var invalid = (FinishedOrderMass.InvalidInput) mass;
        var diagnostics = DiagnosticMapper.failure(invalid.issues(), "INVALID_INPUT", MASS, null);
        var invalidMass = new Measurement(MassStatus.INVALID_INPUT, null,
                invalid.issues().stream().map(issue -> issue.code().name()).distinct().toList());
        // A missing component in InvalidInput is not a measured zero or a component-specific error.
        var laminate = invalid.issues().stream().anyMatch(issue -> issue.field().filter("laminateDensity"::equals).isPresent())
                ? invalidMass : unlaminated ? new Measurement(MassStatus.NOT_APPLICABLE, null, List.of()) : null;
        return new Mass(invalid.paper().map(CalculationResponseMapper::measurement).orElse(null),
                laminate, invalidMass, diagnostics);
    }

    private static Measurement measurement(FinishedOrderMass.Measurement measurement) {
        if (measurement instanceof FinishedOrderMass.Available available) {
            return new Measurement(MassStatus.valueOf(available.densityStatus().name()), decimal(available.grams()), List.of());
        }
        if (measurement instanceof FinishedOrderMass.DataUnavailable missing) {
            return new Measurement(MassStatus.DATA_UNAVAILABLE, null, missing.reasons().stream().map(Enum::name).toList());
        }
        return new Measurement(MassStatus.NOT_APPLICABLE, null, List.of());
    }

    private static Price unavailable(List<DiagnosticDto> diagnostics) {
        return new Price(PriceStatus.UNAVAILABLE, null, diagnostics);
    }

    private static Orientation orientation(LayoutInput.Orientation orientation) {
        return Orientation.valueOf(orientation.name());
    }

    private static Dimensions dimensions(BigDecimal width, BigDecimal height) {
        return new Dimensions(decimal(width), decimal(height));
    }

    private static String decimal(BigDecimal value) {
        return value.toPlainString();
    }
}
