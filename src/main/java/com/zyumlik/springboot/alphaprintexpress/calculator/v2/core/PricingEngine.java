package com.zyumlik.springboot.alphaprintexpress.calculator.v2.core;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.CalculationIssue.Code.AMBIGUOUS_RATE;
import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.CalculationIssue.Code.INVALID_RATE;
import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.CalculationIssue.Code.INVALID_VALUE;
import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.CalculationIssue.Code.MISSING_RATE;
import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.CalculationIssue.Code.MISSING_SETTING;
import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.CalculationIssue.Code.UNCONFIRMED_PRODUCTION_PLAN;
import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.TariffContext.PrintSide.COLOR;
import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.TariffContext.PrintSide.MONOCHROME;

/** Evaluates one verified plan against the order's shared, resolved price list. */
public final class PricingEngine {
    private static final List<Integer> PRINT_TIERS = List.of(1, 5, 10, 20, 30, 50, 100, 200, 300, 500, 1000);
    private static final List<Integer> LAMINATION_TIERS = List.of(1, 10, 25, 50, 100, 250, 500);

    public enum Mode { STANDARD, PRO }

    public record LongSheetProfile(BigDecimal thresholdMm, int smallRunMaximumSheets,
                                   BigDecimal smallRunMultiplier, BigDecimal largeRunMultiplier) {
        public static final LongSheetProfile DEFAULT =
                new LongSheetProfile(BigDecimal.valueOf(487), 50, BigDecimal.valueOf(2), new BigDecimal("1.5"));

        public LongSheetProfile {
            if (thresholdMm.signum() <= 0 || smallRunMaximumSheets <= 0
                    || smallRunMultiplier.signum() <= 0 || largeRunMultiplier.signum() <= 0) {
                throw new IllegalArgumentException("Invalid long-sheet profile");
            }
        }

        BigDecimal multiplier(OrderCalculator.Plan plan, Optional<BigDecimal> fixed) {
            var sheet = plan.layout().sheet();
            if (sheet.widthMm().max(sheet.heightMm()).compareTo(thresholdMm) <= 0) {
                return BigDecimal.ONE;
            }
            return fixed.orElse(plan.requiredSheets() <= smallRunMaximumSheets ? smallRunMultiplier : largeRunMultiplier);
        }

        private boolean samePolicy(LongSheetProfile other) {
            return thresholdMm.compareTo(other.thresholdMm) == 0
                    && smallRunMaximumSheets == other.smallRunMaximumSheets
                    && smallRunMultiplier.compareTo(other.smallRunMultiplier) == 0
                    && largeRunMultiplier.compareTo(other.largeRunMultiplier) == 0;
        }
    }

    /** Mode and material mappings come from trusted settings. The optional fixed multiplier is the Pro override. */
    public record Settings(Mode mode, LongSheetProfile longSheets, Optional<BigDecimal> fixedMultiplier,
                           Map<OrderCalculator.Film, String> specialFilmTariffNames) {
        public Settings {
            Objects.requireNonNull(mode, "mode");
            Objects.requireNonNull(longSheets, "longSheets");
            Objects.requireNonNull(fixedMultiplier, "fixedMultiplier");
            specialFilmTariffNames = Map.copyOf(specialFilmTariffNames);
        }

        public Settings(Mode mode, LongSheetProfile longSheets, Optional<BigDecimal> fixedMultiplier) {
            this(mode, longSheets, fixedMultiplier, Map.of());
        }

        /** Resolves the exact tariff name and thickness without consulting the physical roll catalog. */
        public Optional<TariffContext.FilmSelection> resolveFilmTariff(OrderCalculator.Film film) {
            var name = film.specialMaterialKey().isPresent() ? specialFilmTariffNames.get(film)
                    : switch (film.surface()) {
                        case GLOSSY -> "Глянцевая рулонная";
                        case MATTE -> "Матовая рулонная";
                        case UNSPECIFIED -> null;
                    };
            return Optional.ofNullable(name).filter(value -> !value.isBlank())
                    .map(value -> new TariffContext.FilmSelection(value, film.thicknessMicrons()));
        }

        boolean samePolicy(Settings other) {
            return other != null && mode == other.mode && longSheets.samePolicy(other.longSheets)
                    && fixedMultiplier.map(BigDecimal::stripTrailingZeros)
                    .equals(other.fixedMultiplier.map(BigDecimal::stripTrailingZeros))
                    && specialFilmTariffNames.equals(other.specialFilmTariffNames);
        }
    }

    public sealed interface Result permits Calculated, Rejected {
        OrderCalculator.Price price();
    }

    public enum Failure { INVALID_INPUT, DATA_UNAVAILABLE }

    public record Rejected(Failure kind, OrderCalculator.Unpriced price) implements Result {}

    /** All components are exact extended prices, after the applicable long-sheet multiplier. */
    public record Breakdown(BigDecimal paperRubles, BigDecimal printingRubles, BigDecimal laminationRubles,
                            Map<Pricing.Operation, BigDecimal> finishingRubles,
                            Map<TariffContext.PrintSide, TariffContext.Tier> printingTiers,
                            Optional<TariffContext.Tier> laminationTier, BigDecimal longSheetMultiplier) {
        public Breakdown {
            finishingRubles = Map.copyOf(finishingRubles);
            printingTiers = Map.copyOf(printingTiers);
        }

        private BigDecimal rawTotal() {
            return finishingRubles.values().stream().reduce(paperRubles.add(printingRubles).add(laminationRubles),
                    BigDecimal::add);
        }
    }

    public static final class Calculated implements Result {
        private final Breakdown breakdown;
        private final OrderCalculator.Request order;
        private final OrderCalculator.Plan plan;
        private final OrderCalculator.AvailableTariffs tariffs;
        private final Pricing.PriceTotals totals;
        private final Settings settings;
        private final OrderCalculator.Priced price;

        private Calculated(Breakdown breakdown, OrderCalculator.Request order, OrderCalculator.Plan plan,
                           OrderCalculator.AvailableTariffs tariffs, Settings settings) {
            this.breakdown = breakdown;
            this.order = order;
            this.plan = plan;
            this.tariffs = tariffs;
            this.settings = settings;
            totals = OrderTotal.calculate(breakdown.rawTotal(), plan.quantity());
            price = new OrderCalculator.Priced(this);
        }

        public Breakdown breakdown() {
            return breakdown;
        }

        @Override
        public OrderCalculator.Priced price() {
            return price;
        }

        OrderCalculator.Request order() { return order; }

        OrderCalculator.Plan plan() { return plan; }

        OrderCalculator.AvailableTariffs tariffs() { return tariffs; }

        Pricing.PriceTotals totals() { return totals; }

        Settings settings() { return settings; }
    }

    public Result calculate(OrderCalculator.Request order, OrderCalculator.Plan plan, Pricing.PriceBasis basis,
                            Settings settings) {
        Objects.requireNonNull(order, "order");
        Objects.requireNonNull(plan, "plan");
        Objects.requireNonNull(basis, "basis");
        Objects.requireNonNull(settings, "settings");
        var issues = new ArrayList<CalculationIssue>();
        order.invalidInput().ifPresent(invalid -> issues.addAll(invalid.issues()));
        try {
            OrderCalculator.requireCompatiblePlan(order, plan, basis);
            if (basis == Pricing.PriceBasis.PRODUCTION && !plan.canPriceProduction(order)) {
                issues.add(issue(UNCONFIRMED_PRODUCTION_PLAN, "plan", Map.of()));
            }
        } catch (IllegalArgumentException incompatible) {
            issues.add(issue(INVALID_VALUE, "plan", Map.of("reason", incompatible.getMessage())));
        }
        if (order.longSheetRule().isPresent() || settings.fixedMultiplier()
                .filter(fixed -> settings.mode() != Mode.PRO || fixed.compareTo(BigDecimal.ONE) < 0).isPresent()) {
            issues.add(issue(INVALID_VALUE, "longSheetMultiplier", Map.of()));
        }
        for (var operation : Pricing.Operation.values()) {
            var count = order.operationsPerProduct().getOrDefault(operation, 0);
            if (count < 0 || (isFixed(operation) && count > 1)) {
                issues.add(issue(INVALID_VALUE, "operations." + operation.name(), Map.of("count", Integer.toString(count))));
            }
        }
        if (!issues.isEmpty()) {
            return rejected(Failure.INVALID_INPUT, issues);
        }
        if (order.tariffs() instanceof OrderCalculator.UnavailableTariffs unavailable) {
            return rejected(Failure.DATA_UNAVAILABLE, unavailable.issues());
        }
        var tariffs = (OrderCalculator.AvailableTariffs) order.tariffs();
        var rates = tariffs.rates();
        validateSelection(order, rates, settings, issues);
        validateRate(rates.paperPerSheet(), "paper", Map.of(), issues);

        int sheets = plan.requiredSheets();
        var impressions = impressions(order.chroma());
        int printStep = rates.type() == TariffContext.Type.AGENCY ? 1000 : tierFor(PRINT_TIERS, sheets);
        Map<TariffContext.PrintSide, TariffContext.Tier> printTiers = new EnumMap<>(TariffContext.PrintSide.class);
        for (var side : TariffContext.PrintSide.values()) {
            if (impressions.containsKey(side)) {
                selectTier(rates.printing().getOrDefault(side, List.of()), printStep, "chroma." + side.name(), issues)
                        .ifPresent(tier -> printTiers.put(side, tier));
            }
        }
        var lamination = plan.lamination().isPresent()
                ? selectTier(rates.lamination(), tierFor(LAMINATION_TIERS, sheets), "lamination", issues)
                : Optional.<TariffContext.Tier>empty();
        Map<Pricing.Operation, BigDecimal> finishing = new EnumMap<>(Pricing.Operation.class);
        for (var operation : Pricing.Operation.values()) {
            int count = order.operationsPerProduct().getOrDefault(operation, 0);
            if (count == 0) {
                continue;
            }
            var field = "operations." + operation.name();
            var rate = rates.finishing().get(operation);
            if (rate == null) {
                issues.add(issue(MISSING_RATE, field, Map.of()));
            } else {
                validateRate(rate, field, Map.of(), issues);
                finishing.put(operation, rate.rubles().multiply(BigDecimal.valueOf(count))
                        .multiply(BigDecimal.valueOf(order.quantity())));
            }
        }
        if (!issues.isEmpty()) {
            return rejected(Failure.DATA_UNAVAILABLE, issues);
        }

        var multiplier = settings.longSheets().multiplier(plan, settings.fixedMultiplier());
        var scaledSheets = BigDecimal.valueOf(sheets).multiply(multiplier);
        var printingPerSheet = BigDecimal.ZERO;
        for (var entry : printTiers.entrySet()) {
            printingPerSheet = printingPerSheet.add(entry.getValue().perSheet().rubles()
                    .multiply(BigDecimal.valueOf(impressions.get(entry.getKey()))));
        }
        var breakdown = new Breakdown(rates.paperPerSheet().rubles().multiply(scaledSheets),
                printingPerSheet.multiply(scaledSheets),
                lamination.map(tier -> tier.perSheet().rubles().multiply(scaledSheets)).orElse(BigDecimal.ZERO),
                finishing, printTiers, lamination, multiplier);
        return new Calculated(breakdown, order, plan, tariffs, settings);
    }

    private static void validateSelection(OrderCalculator.Request order, TariffContext rates, Settings settings,
                                          List<CalculationIssue> issues) {
        if (rates.selection().isEmpty()) {
            issues.add(issue(MISSING_RATE, "tariffSelection", Map.of()));
            return;
        }
        var selection = rates.selection().orElseThrow();
        var paper = selection.paper();
        if (!paper.tariffPositionKey().equals(order.paperTariffPositionKey())
                || order.paperDensity().filter(density -> density.gramsPerSquareMetre()
                .compareTo(BigDecimal.valueOf(paper.densityGramsPerSquareMetre())) != 0).isPresent()) {
            issues.add(issue(MISSING_RATE, "paper", Map.of("requested", order.paperTariffPositionKey(),
                    "candidateKey", paper.tariffPositionKey())));
        }
        if (order.lamination() instanceof OrderCalculator.RollLamination roll) {
            var expected = settings.resolveFilmTariff(roll.film());
            if (expected.isEmpty()) {
                issues.add(issue(MISSING_SETTING, "lamination.tariffName", Map.of()));
            } else if (!expected.equals(selection.film())) {
                var film = expected.orElseThrow();
                issues.add(issue(MISSING_RATE, "lamination", Map.of("requested", film.tariffName(),
                        "thickness", Integer.toString(film.thicknessMicrons()))));
            }
        }
    }

    private static Optional<TariffContext.Tier> selectTier(List<TariffContext.Tier> tiers, int step, String field,
                                                         List<CalculationIssue> issues) {
        var matches = tiers.stream().filter(tier -> tier.minimumSheets() == step).toList();
        var details = Map.of("tier", Integer.toString(step));
        if (matches.isEmpty()) {
            issues.add(issue(MISSING_RATE, field, details));
        } else if (matches.size() > 1) {
            var keys = matches.stream().map(tier -> tier.perSheet().key()).sorted().toList();
            issues.add(issue(AMBIGUOUS_RATE, field, Map.of("tier", Integer.toString(step),
                    "candidateKeys", String.join(",", keys))));
        } else {
            var tier = matches.get(0);
            validateRate(tier.perSheet(), field, details, issues);
            return Optional.of(tier);
        }
        return Optional.empty();
    }

    private static void validateRate(TariffContext.Rate rate, String field, Map<String, String> details,
                                     List<CalculationIssue> issues) {
        if (rate.rubles().signum() < 0) {
            var parameters = new HashMap<>(details);
            parameters.put("rateKey", rate.key());
            parameters.put("rubles", rate.rubles().toPlainString());
            issues.add(issue(INVALID_RATE, field, parameters));
        }
    }

    private static int tierFor(List<Integer> thresholds, int sheets) {
        int tier = thresholds.get(0);
        for (int threshold : thresholds) {
            if (threshold > sheets) {
                break;
            }
            tier = threshold;
        }
        return tier;
    }

    private static boolean isFixed(Pricing.Operation operation) {
        return switch (operation) {
            case CUTTING, ROUND_CORNERS, BADGE_HOLE -> true;
            case CREASING, FOLDING, PERFORATION, DRILLING -> false;
        };
    }

    private static Map<TariffContext.PrintSide, Integer> impressions(Pricing.Chroma chroma) {
        return switch (chroma) {
            case COLOR_ONE_SIDE -> Map.of(COLOR, 1);
            case COLOR_BOTH_SIDES -> Map.of(COLOR, 2);
            case COLOR_AND_MONO -> Map.of(COLOR, 1, MONOCHROME, 1);
            case MONO_ONE_SIDE -> Map.of(MONOCHROME, 1);
            case MONO_BOTH_SIDES -> Map.of(MONOCHROME, 2);
        };
    }

    private static CalculationIssue issue(CalculationIssue.Code code, String field, Map<String, String> parameters) {
        return new CalculationIssue(code, Optional.of(field), parameters);
    }

    private static Rejected rejected(Failure kind, List<CalculationIssue> issues) {
        return new Rejected(kind, new OrderCalculator.Unpriced(issues, Optional.of(kind)));
    }
}
