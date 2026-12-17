package com.zyumlik.springboot.alphaprintexpress.calculator.v2.core;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;

/** Contract for coordinating a single order with one resolved tariff snapshot. */
public interface OrderCalculator {
    Result calculate(Request request);

    /** Creates a coordinator for an already resolved, trusted calculation context. */
    static OrderCalculator forContext(ProductionPlanner.Technology technology, CompatibilityProfile profile,
                                      PricingEngine.Settings pricingSettings) {
        return new DefaultOrderCalculator(technology, profile, pricingSettings);
    }

    record Request(
            LayoutInput layout,
            int quantity,
            String paperTariffPositionKey,
            Optional<FinishedOrderMass.PaperDensity> paperDensity,
            Pricing.Chroma chroma,
            Lamination lamination,
            Map<Pricing.Operation, Integer> operationsPerProduct,
            TariffSnapshot tariffs,
            Optional<Pricing.LongSheetRule> longSheetRule,
            Pricing.PriceBasis requestedPriceBasis) {
        public Request {
            Objects.requireNonNull(layout, "layout");
            if (quantity <= 0) {
                throw new IllegalArgumentException("quantity must be positive");
            }
            Objects.requireNonNull(paperTariffPositionKey, "paperTariffPositionKey");
            Objects.requireNonNull(paperDensity, "paperDensity");
            Objects.requireNonNull(chroma, "chroma");
            Objects.requireNonNull(lamination, "lamination");
            operationsPerProduct = Pricing.copyOperations(operationsPerProduct);
            Objects.requireNonNull(tariffs, "tariffs");
            Objects.requireNonNull(longSheetRule, "longSheetRule");
            Objects.requireNonNull(requestedPriceBasis, "requestedPriceBasis");
            var film = lamination instanceof RollLamination roll ? Optional.of(roll.film()) : Optional.<Film>empty();
            if (tariffs instanceof AvailableTariffs available && !available.film().equals(film)) {
                throw new IllegalArgumentException("The lamination tariffs must match the selected surface and thickness");
            }
        }

        public Optional<BigDecimal> commercialRollWidthMm() {
            return lamination instanceof RollLamination roll ? roll.commercialRollWidthMm() : Optional.empty();
        }

        Request withQuantity(int quantity) {
            return new Request(layout, quantity, paperTariffPositionKey, paperDensity, chroma, lamination,
                    operationsPerProduct, tariffs, longSheetRule, requestedPriceBasis);
        }

        /** The basis is a selection of an existing result, not a change to the order being calculated. */
        boolean matchesCalculation(Request other) {
            return this == other || (tariffs == other.tariffs() && layout.equals(other.layout()) && quantity == other.quantity()
                    && paperTariffPositionKey.equals(other.paperTariffPositionKey())
                    && paperDensity.equals(other.paperDensity()) && chroma == other.chroma()
                    && lamination.equals(other.lamination()) && operationsPerProduct.equals(other.operationsPerProduct())
                    && longSheetRule.equals(other.longSheetRule()));
        }

        /** Order-wide validation. Laminate density is validated only when calculating mass. */
        public Optional<FinishedOrderMass.InvalidInput> invalidInput() {
            return paperDensity.filter(density -> density.gramsPerSquareMetre().signum() <= 0)
                    .map(density -> new FinishedOrderMass.InvalidInput(List.of(new CalculationIssue(
                            CalculationIssue.Code.INVALID_VALUE, Optional.of("paperGramsPerSquareMetre"), Map.of()))));
        }
    }

    sealed interface TariffSnapshot permits AvailableTariffs, UnavailableTariffs {}

    /** Application identifies the surface and thickness of the resolved legacy lamination row. */
    record AvailableTariffs(TariffContext rates, Optional<Film> film) implements TariffSnapshot {
        public AvailableTariffs {
            Objects.requireNonNull(rates, "rates");
            Objects.requireNonNull(film, "film");
            if (film.isEmpty() != rates.lamination().isEmpty()) {
                throw new IllegalArgumentException("A resolved film selection and its lamination tiers must be supplied together");
            }
        }
    }

    record UnavailableTariffs(List<CalculationIssue> issues) implements TariffSnapshot {
        public UnavailableTariffs {
            issues = CalculationIssue.requiredIssues(issues);
        }
    }

    sealed interface Lamination permits NoLamination, RollLamination {}

    record NoLamination() implements Lamination {}

    record RollWidths(BigDecimal baseMm, BigDecimal productionMm) {
        public RollWidths {
            if (Objects.requireNonNull(baseMm, "baseMm").signum() <= 0
                    || Objects.requireNonNull(productionMm, "productionMm").signum() <= 0) {
                throw new IllegalArgumentException("Roll widths must be positive");
            }
        }

        boolean matches(RollWidths other) {
            return same(baseMm, other.baseMm) && same(productionMm, other.productionMm);
        }
    }

    record Film(LaminateSpecification.Surface surface, int thicknessMicrons, Optional<String> specialMaterialKey) {
        private static final BigDecimal BASE_WIDTH_MM = BigDecimal.valueOf(330);
        private static final BigDecimal NARROW_WIDTH_MM = BigDecimal.valueOf(305);
        private static final Map<Integer, BigDecimal> ORDINARY_PREFERRED_WIDTHS =
                Map.of(32, BASE_WIDTH_MM, 75, BASE_WIDTH_MM, 125, NARROW_WIDTH_MM, 250, NARROW_WIDTH_MM);

        public Film {
            Objects.requireNonNull(surface, "surface");
            Objects.requireNonNull(specialMaterialKey, "specialMaterialKey");
            if (thicknessMicrons <= 0) {
                throw new IllegalArgumentException("Roll lamination thickness must be positive");
            }
            if (specialMaterialKey.filter(String::isBlank).isPresent()) {
                throw new IllegalArgumentException("A special material key must not be blank");
            }
            if (specialMaterialKey.isEmpty() && surface == LaminateSpecification.Surface.UNSPECIFIED) {
                throw new IllegalArgumentException("Ordinary film requires a matte or glossy surface");
            }
        }

        public Film(LaminateSpecification.Surface surface, int thicknessMicrons) {
            this(surface, thicknessMicrons, Optional.empty());
        }

        /** The built-in production width for standard film. Configured selections use RollLamination. */
        public BigDecimal productionRollWidthMm() {
            if (specialMaterialKey.isPresent()) {
                throw new IllegalArgumentException("A special material requires its configured width policy");
            }
            var width = ORDINARY_PREFERRED_WIDTHS.get(thicknessMicrons);
            if (width == null) {
                throw new IllegalArgumentException("A width policy is required for this film thickness");
            }
            return width;
        }

        public static List<Integer> ordinaryThicknessesMicrons() {
            return ORDINARY_PREFERRED_WIDTHS.keySet().stream().sorted().toList();
        }

        /** Approved physical widths in priority order for ordinary film. */
        public List<BigDecimal> ordinaryProductionWidthsMm() {
            var preferred = productionRollWidthMm();
            return preferred.equals(BASE_WIDTH_MM) ? List.of(preferred, NARROW_WIDTH_MM) : List.of(preferred);
        }

        public RollWidths ordinaryWidths(Optional<BigDecimal> requested) {
            var physical = ordinaryProductionWidthsMm();
            var preferred = physical.get(0);
            var selected = requested.filter(width -> !same(BASE_WIDTH_MM, width))
                    .map(width -> physical.stream().filter(candidate -> same(candidate, width)).findFirst()
                            .orElseThrow(() -> new IllegalArgumentException("The requested roll width is unavailable for this thickness")))
                    .orElse(preferred);
            return new RollWidths(BASE_WIDTH_MM, selected);
        }
    }

    /** Empty requested width uses the Standard policy. An explicit width is a Pro selection. */
    record RollLamination(
            Film film,
            Optional<BigDecimal> requestedRollWidthMm,
            Optional<LaminateSpecification> productionMaterial,
            RollWidths widths) implements Lamination {
        public RollLamination {
            Objects.requireNonNull(film, "film");
            Objects.requireNonNull(requestedRollWidthMm, "requestedRollWidthMm");
            Objects.requireNonNull(productionMaterial, "productionMaterial");
            Objects.requireNonNull(widths, "widths");
            if (film.specialMaterialKey().isEmpty() && !film.ordinaryWidths(requestedRollWidthMm).matches(widths)) {
                throw new IllegalArgumentException("Ordinary film must use the approved width policy");
            }
            if (requestedRollWidthMm.isPresent()) {
                var width = requestedRollWidthMm.orElseThrow();
                if (!same(width, widths.baseMm()) && !same(width, widths.productionMm())) {
                    throw new IllegalArgumentException("The requested roll width is unavailable for this thickness");
                }
            }
            if (productionMaterial.isPresent()) {
                var spec = productionMaterial.orElseThrow();
                if (spec.surface() != film.surface() || spec.roll().thicknessMicrons() != film.thicknessMicrons()
                        || !same(spec.roll().widthMm(), widths.productionMm())
                        || film.specialMaterialKey().filter(key -> !key.equals(spec.roll().materialKey())).isPresent()) {
                    throw new IllegalArgumentException("The production material must match the selected film and actual roll width");
                }
            }
        }

        public RollLamination(Film film, Optional<BigDecimal> requestedRollWidthMm,
                              Optional<LaminateSpecification> productionMaterial) {
            this(film, requestedRollWidthMm, productionMaterial, film.ordinaryWidths(Optional.empty()));
        }

        public Optional<BigDecimal> commercialRollWidthMm() {
            var baseWidth = widths.baseMm();
            if (same(widths.productionMm(), baseWidth)) {
                return Optional.empty();
            }
            return requestedRollWidthMm.or(() -> Optional.of(baseWidth)).filter(width -> same(width, baseWidth));
        }

        public Optional<CalculationIssue> rollWidthWarning() {
            return commercialRollWidthMm().map(width -> new CalculationIssue(CalculationIssue.Code.COMMERCIAL_ASSUMPTION,
                    Optional.of("lamination"), Map.of("assumedWidthMm", width.toPlainString(),
                            "actualWidthMm", widths.productionMm().toPlainString())));
        }

        Optional<String> requestedMaterialKey() {
            return film.specialMaterialKey().or(() -> productionMaterial.map(spec -> spec.roll().materialKey()));
        }
    }

    record RollPass(RollLaminationEngine.Roll roll, LaminateSpecification.Surface surface,
                    LayoutInput.Orientation feedOrientation) {
        public RollPass {
            Objects.requireNonNull(roll, "roll");
            Objects.requireNonNull(surface, "surface");
            Objects.requireNonNull(feedOrientation, "feedOrientation");
        }
    }

    /** An existing grid and its sheet count, with coverage checked against the supplied roll pass. */
    final class Plan {
        private final Layout layout;
        private final int quantity;
        private final int requiredSheets;
        private final Optional<LaminateSpecification.Surface> surface;
        private final Optional<RollLaminationEngine.Plan> lamination;
        private final Optional<LaminateSpecification> productionMaterial;
        private final ProductionPlanner.PlanApproval approval;

        public Plan(Layout layout, int quantity, int requiredSheets, Optional<RollPass> rollPass) {
            this(layout, quantity, requiredSheets, rollPass, Optional.empty());
        }

        public Plan(Layout layout, int quantity, int requiredSheets, Optional<RollPass> rollPass,
                    Optional<LaminateSpecification> productionMaterial) {
            this.layout = Objects.requireNonNull(layout, "layout");
            Objects.requireNonNull(rollPass, "rollPass");
            this.productionMaterial = Objects.requireNonNull(productionMaterial, "productionMaterial");
            approval = null;
            productionMaterial.ifPresent(material -> {
                if (rollPass.filter(pass -> material.matches(pass.roll(), pass.surface())).isEmpty()) {
                    throw new IllegalArgumentException("The production material must match the plan's roll and surface");
                }
            });
            this.quantity = quantity;
            this.requiredSheets = requiredSheets;
            if (quantity <= 0 || requiredSheets != (quantity - 1L) / layout.capacity() + 1) {
                throw new IllegalArgumentException("The sheet count must cover the order at the layout capacity");
            }
            requireGridOnSheet(layout);
            surface = rollPass.map(RollPass::surface);
            lamination = rollPass.map(pass -> {
                var request = new RollLaminationEngine.Request(layout.sheet(), pass.feedOrientation(), pass.roll(),
                        requiredSheets, OptionalInt.of(quantity), Optional.of(layout));
                var result = new RollLaminationEngine().calculate(request);
                if (result instanceof RollLaminationEngine.Success success && success.plan().products()
                        .filter(coverage -> coverage.positionsPerSheet() == layout.capacity()
                                && coverage.fullyCoveredPositionsPerSheet() == layout.capacity()).isPresent()) {
                    return success.plan();
                }
                throw new CoverageRejected(result);
            });
        }

        Plan(ProductionPlanner.PlanApproval approval) {
            var checked = approval.plan();
            layout = checked.layout;
            quantity = checked.quantity;
            requiredSheets = checked.requiredSheets;
            surface = checked.surface;
            lamination = checked.lamination;
            productionMaterial = checked.productionMaterial;
            this.approval = approval;
        }

        boolean canPriceProduction(Request request) {
            return lamination.isEmpty() || approvedFor(request, Pricing.PriceBasis.PRODUCTION);
        }

        private boolean approvedFor(Request request, Pricing.PriceBasis basis) {
            return approval != null && approval.appliesTo(request, basis);
        }

        Plan withFullQuantity(Request source, int fullQuantity) {
            requireCompatiblePlan(source, this, Pricing.PriceBasis.PRODUCTION);
            if (!canPriceProduction(source) || fullQuantity <= quantity
                    || fullQuantity % layout.capacity() != 0
                    || fullQuantity / layout.capacity() != requiredSheets) {
                throw new IllegalArgumentException("The full yield must fill the approved production sheets");
            }
            var rollPass = lamination.map(pass -> new RollPass(pass.roll(), surface.orElseThrow(),
                    pass.feedOrientation()));
            var full = new Plan(layout, fullQuantity, requiredSheets, rollPass, productionMaterial);
            return approval == null ? full : new Plan(approval.forFullYield(full));
        }

        void requireSamePlanningContext(Plan other) {
            if (approval != null && other.approval != null && !approval.matchesContext(other.approval)) {
                throw new IllegalArgumentException("Both approved plans must use the same order and technology snapshot");
            }
        }

        static final class CoverageRejected extends IllegalArgumentException {
            private final RollLaminationEngine.Result result;

            private CoverageRejected(RollLaminationEngine.Result result) {
                super("The roll must fully cover the layout");
                this.result = result;
            }

            RollLaminationEngine.Result result() {
                return result;
            }
        }

        public Layout layout() {
            return layout;
        }

        public int quantity() {
            return quantity;
        }

        public int requiredSheets() {
            return requiredSheets;
        }

        public Optional<RollLaminationEngine.Plan> lamination() {
            return lamination;
        }

        public Optional<LaminateSpecification> productionMaterial() {
            return productionMaterial;
        }
    }

    sealed interface Variant permits Planned, NoPlan {}

    record Planned(Plan plan, Price price, List<CalculationIssue> warnings) implements Variant {
        public Planned {
            Objects.requireNonNull(plan, "plan");
            Objects.requireNonNull(price, "price");
            warnings = List.copyOf(warnings);
            if (price instanceof Priced priced && priced.plan() != plan) {
                throw new IllegalArgumentException("The price must belong to this plan");
            }
        }

        public Planned(Plan plan, Price price) {
            this(plan, price, List.of());
        }
    }

    final class NoPlan implements Variant {
        private record WarningSource(Request request, Optional<CalculationIssue> warning) {}

        private final List<CalculationIssue> issues;
        private final Optional<ProductionPlanner.FailureKind> failureKind;
        private final Optional<WarningSource> warningSource;

        private NoPlan(List<CalculationIssue> issues, Optional<ProductionPlanner.FailureKind> failureKind,
                       Optional<WarningSource> warningSource) {
            this.issues = CalculationIssue.requiredIssues(issues);
            this.failureKind = Objects.requireNonNull(failureKind, "failureKind");
            this.warningSource = warningSource;
        }

        public NoPlan(List<CalculationIssue> issues, Optional<ProductionPlanner.FailureKind> failureKind) {
            this(issues, failureKind, Optional.empty());
        }

        public NoPlan(List<CalculationIssue> issues) {
            this(issues, Optional.empty());
        }

        NoPlan(ProductionPlanner.Failed failure, Request request, Optional<CalculationIssue> warning) {
            this(failure.issues(), Optional.of(failure.kind()), Optional.of(new WarningSource(request, warning)));
        }

        public List<CalculationIssue> issues() {
            return issues;
        }

        public Optional<ProductionPlanner.FailureKind> failureKind() {
            return failureKind;
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof NoPlan failure && issues.equals(failure.issues)
                    && failureKind.equals(failure.failureKind);
        }

        @Override
        public int hashCode() {
            return Objects.hash(issues, failureKind);
        }

        @Override
        public String toString() {
            return "NoPlan[issues=" + issues + ", failureKind=" + failureKind + "]";
        }
    }

    sealed interface Price permits Priced, Unpriced {}

    final class Priced implements Price {
        private final Plan plan;
        private final AvailableTariffs tariffs;
        private final Pricing.PriceTotals totals;
        private final PricingEngine.Calculated calculation;

        /** Historical monetary representation for unbound contexts. It has no authority to select an order total. */
        public Priced(Plan plan, AvailableTariffs tariffs, Pricing.PriceTotals totals) {
            this.plan = Objects.requireNonNull(plan, "plan");
            this.tariffs = Objects.requireNonNull(tariffs, "tariffs");
            this.totals = Objects.requireNonNull(totals, "totals");
            calculation = null;
            if (tariffs.rates().selection().isPresent()) {
                throw new IllegalArgumentException("A bound tariff snapshot requires a calculated price");
            }
        }

        Priced(PricingEngine.Calculated calculation) {
            this.calculation = Objects.requireNonNull(calculation, "calculation");
            plan = calculation.plan();
            tariffs = calculation.tariffs();
            totals = calculation.totals();
        }

        public Plan plan() {
            return plan;
        }

        public AvailableTariffs tariffs() {
            return tariffs;
        }

        public Pricing.PriceTotals totals() {
            return totals;
        }

        public Optional<PricingEngine.Breakdown> breakdown() {
            return Optional.ofNullable(calculation).map(PricingEngine.Calculated::breakdown);
        }

        private boolean matchesOrder(Request request) {
            return tariffs == request.tariffs() && (calculation == null || calculation.order().matchesCalculation(request));
        }

        private boolean usesSameSettings(Priced other) {
            return calculation == null || other.calculation == null
                    || calculation.settings().samePolicy(other.calculation.settings());
        }
    }

    record Unpriced(List<CalculationIssue> issues, Optional<PricingEngine.Failure> failureKind) implements Price {
        public Unpriced {
            issues = CalculationIssue.requiredIssues(issues);
            Objects.requireNonNull(failureKind, "failureKind");
        }

        public Unpriced(List<CalculationIssue> issues) {
            this(issues, Optional.empty());
        }
    }

    /** Each variant shares the request's tariff snapshot and retains its own plan and price outcome. */
    record Result(Request request, Variant production, Optional<Variant> commercial,
                  Optional<CalculationIssue> rollWidthWarning, Optional<FullYield> fullYield) {
        public Result {
            Objects.requireNonNull(request, "request");
            Objects.requireNonNull(production, "production");
            Objects.requireNonNull(commercial, "commercial");
            Objects.requireNonNull(rollWidthWarning, "rollWidthWarning");
            if (commercial.isPresent() != request.commercialRollWidthMm().isPresent()) {
                throw new IllegalArgumentException("The commercial outcome must match the applicable roll policy");
            }
            requireCompatibleVariant(request, production, Pricing.PriceBasis.PRODUCTION);
            if (Objects.requireNonNull(fullYield, "fullYield").isPresent()) {
                fullYield.orElseThrow().requireSource(request, production);
            }
            commercial.ifPresent(value -> requireCompatibleVariant(request, value, Pricing.PriceBasis.COMMERCIAL));
            var expectedWarning = expectedRollWidthWarning(request, production, commercial);
            if (!expectedWarning.equals(rollWidthWarning)) {
                throw new IllegalArgumentException("The roll width warning must match the planning outcome");
            }
            rollWidthWarning = expectedWarning;
            if (production instanceof Planned actual && commercial.orElse(null) instanceof Planned estimate) {
                actual.plan().requireSamePlanningContext(estimate.plan());
                if (actual.plan().approvedFor(request, Pricing.PriceBasis.PRODUCTION)
                        && estimate.plan().approvedFor(request, Pricing.PriceBasis.COMMERCIAL)
                        && actual.price() instanceof Priced actualPrice && estimate.price() instanceof Priced estimatePrice
                        && !actualPrice.usesSameSettings(estimatePrice)) {
                    throw new IllegalArgumentException("Both prices must use the same order pricing settings");
                }
            }
            var invalid = request.invalidInput();
            if (invalid.isPresent()) {
                var unpriced = new Unpriced(invalid.orElseThrow().issues(), Optional.of(PricingEngine.Failure.INVALID_INPUT));
                production = withoutPrice(production, unpriced);
                commercial = commercial.map(variant -> withoutPrice(variant, unpriced));
            }
        }

        public Result(Request request, Variant production, Optional<Variant> commercial,
                      Optional<CalculationIssue> rollWidthWarning) {
            this(request, production, commercial, rollWidthWarning, Optional.empty());
        }

        /** Reassembles the warning from the planner's evidence when it is available. */
        public Result(Request request, Variant production, Optional<Variant> commercial) {
            this(request, production, commercial, expectedRollWidthWarning(request, production, commercial));
        }

        /** Selects a basis from the existing variants without planning or pricing again. */
        public Result withPriceBasis(Pricing.PriceBasis basis) {
            if (request.requestedPriceBasis() == basis) {
                return this;
            }
            var selection = new Request(request.layout(), request.quantity(), request.paperTariffPositionKey(),
                    request.paperDensity(), request.chroma(), request.lamination(), request.operationsPerProduct(),
                    request.tariffs(), request.longSheetRule(), basis);
            return new Result(selection, production, commercial, rollWidthWarning, fullYield);
        }

        /** The selected total requires a calculable production plan and a price issued by the engine. */
        public Optional<Pricing.PriceTotals> selectedTotals() {
            if (!(production instanceof Planned actual) || !actual.plan().canPriceProduction(request)) {
                return Optional.empty();
            }
            return switch (request.requestedPriceBasis()) {
                case PRODUCTION -> totalsOf(production);
                case COMMERCIAL -> commercial.filter(variant -> variant instanceof Planned estimate
                        && estimate.plan().approvedFor(request, Pricing.PriceBasis.COMMERCIAL))
                        .flatMap(OrderCalculator::totalsOf);
            };
        }

        /** Price availability has no effect on mass. Roll mass requires a covered production grid. */
        public FinishedOrderMass.Result mass() {
            return massFor(request, production);
        }
    }

    static FinishedOrderMass.Result massFor(Request request, Variant production) {
        requireCompatibleVariant(request, production, Pricing.PriceBasis.PRODUCTION);
        FinishedOrderMass.Lamination lamination = new FinishedOrderMass.NoLamination();
        if (request.lamination() instanceof RollLamination roll) {
            if (production instanceof Planned planned) {
                var material = planned.plan().productionMaterial().or(roll::productionMaterial);
                lamination = new FinishedOrderMass.RollLamination(material);
            } else {
                lamination = new FinishedOrderMass.RollLamination(roll.productionMaterial(), false);
            }
        }
        var product = request.layout().product();
        return new FinishedOrderMass().calculate(new FinishedOrderMass.Request(product.widthMm(),
                product.heightMm(), request.quantity(), request.paperDensity(), lamination));
    }

    private static Optional<CalculationIssue> expectedRollWidthWarning(Request request, Variant production,
                                                                        Optional<Variant> commercial) {
        var actual = plannerWarning(request, production, Pricing.PriceBasis.PRODUCTION);
        var estimate = commercial.flatMap(variant -> plannerWarning(request, variant, Pricing.PriceBasis.COMMERCIAL));
        if (actual.isPresent() && estimate.isPresent() && !actual.equals(estimate)) {
            throw new IllegalArgumentException("The planning outcomes disagree about the roll width warning");
        }
        return actual.or(() -> estimate).orElseGet(() -> {
            // Legacy callers can reconstruct the built-in policy. Special widths always need planner evidence.
            if (request.invalidInput().isEmpty() && request.lamination() instanceof RollLamination roll
                    && roll.film().specialMaterialKey().isEmpty()) {
                return roll.rollWidthWarning();
            }
            return Optional.empty();
        });
    }

    /** A present outer value distinguishes a confirmed absence of a warning from missing planner evidence. */
    private static Optional<Optional<CalculationIssue>> plannerWarning(Request request, Variant variant,
                                                                       Pricing.PriceBasis basis) {
        if (variant instanceof Planned planned && planned.plan().approvedFor(request, basis)) {
            return Optional.of(planned.plan().approval.rollWidthWarning());
        }
        if (variant instanceof NoPlan failure) {
            return failure.warningSource.filter(source -> source.request().matchesCalculation(request))
                    .map(NoPlan.WarningSource::warning);
        }
        return Optional.empty();
    }

    private static Optional<Pricing.PriceTotals> totalsOf(Variant variant) {
        if (variant instanceof Planned planned && planned.price() instanceof Priced priced && priced.calculation != null) {
            return Optional.of(priced.totals());
        }
        return Optional.empty();
    }

    private static Variant withoutPrice(Variant variant, Unpriced unpriced) {
        if (variant instanceof Planned planned && planned.price() instanceof Priced) {
            return new Planned(planned.plan(), unpriced, planned.warnings());
        }
        return variant;
    }

    private static void requireCompatibleVariant(Request request, Variant variant, Pricing.PriceBasis basis) {
        if (!(variant instanceof Planned planned)) {
            return;
        }
        if (planned.price() instanceof Priced priced && !priced.matchesOrder(request)) {
            throw new IllegalArgumentException("Each price must use this order and its shared tariff snapshot");
        }
        requireCompatiblePlan(request, planned.plan(), basis);
    }

    static void requireCompatiblePlan(Request request, Plan plan, Pricing.PriceBasis basis) {
        if (basis == Pricing.PriceBasis.COMMERCIAL && request.commercialRollWidthMm().isEmpty()) {
            throw new IllegalArgumentException("The order does not have a commercial plan");
        }
        var width = basis == Pricing.PriceBasis.COMMERCIAL ? request.commercialRollWidthMm()
                : request.lamination() instanceof RollLamination roll ? Optional.of(roll.widths().productionMm())
                : Optional.<BigDecimal>empty();
        requireCompatiblePlan(request, plan, width);
        if (basis == Pricing.PriceBasis.COMMERCIAL && plan.productionMaterial().isPresent()) {
            throw new IllegalArgumentException("A commercial plan cannot carry a production specification");
        }
        if (basis == Pricing.PriceBasis.PRODUCTION && request.lamination() instanceof RollLamination roll
                && roll.requestedMaterialKey().filter(key -> !key.equals(
                        plan.lamination().orElseThrow().roll().materialKey())).isPresent()) {
            throw new IllegalArgumentException("The selected production material must match the actual roll");
        }
    }

    private static void requireCompatiblePlan(Request request, Plan plan, Optional<BigDecimal> rollWidth) {
        var grid = plan.layout();
        var input = request.layout();
        if (plan.quantity() != request.quantity() || !same(grid.sheet().widthMm(), input.sheet().widthMm())
                || !same(grid.sheet().heightMm(), input.sheet().heightMm())
                || !same(grid.product().widthMm(), input.product().widthMm())
                || !same(grid.product().heightMm(), input.product().heightMm())
                || !input.settings().allowedFeedOrientations().contains(grid.feedOrientation())
                || !input.settings().allowedProductOrientations().contains(grid.productOrientation())) {
            throw new IllegalArgumentException("The plan must match the order's geometry and quantity");
        }
        requireGridInterval(grid, input.settings().cutMarkIntervalMm());
        if (plan.lamination().isPresent() != rollWidth.isPresent()) {
            throw new IllegalArgumentException("The plan must match the variant's lamination policy");
        }
        if (rollWidth.isPresent()) {
            var pass = plan.lamination().orElseThrow();
            var film = ((RollLamination) request.lamination()).film();
            if (!same(pass.roll().widthMm(), rollWidth.orElseThrow())
                    || pass.roll().thicknessMicrons() != film.thicknessMicrons()
                    || plan.surface.orElseThrow() != film.surface()) {
                throw new IllegalArgumentException("The plan uses a roll incompatible with the variant");
            }
        }
    }

    private static void requireGridInterval(Layout grid, BigDecimal interval) {
        boolean originalProduct = grid.productOrientation() == LayoutInput.Orientation.AS_GIVEN;
        var width = originalProduct ? grid.product().widthMm() : grid.product().heightMm();
        var height = originalProduct ? grid.product().heightMm() : grid.product().widthMm();
        if ((grid.columns() > 1 && !same(grid.columnStepMm(), width.add(interval)))
                || (grid.rows() > 1 && !same(grid.rowStepMm(), height.add(interval)))) {
            throw new IllegalArgumentException("The grid spacing must match the requested interval");
        }
    }

    private static void requireGridOnSheet(Layout layout) {
        boolean originalFeed = layout.feedOrientation() == LayoutInput.Orientation.AS_GIVEN;
        var across = originalFeed ? layout.sheet().widthMm() : layout.sheet().heightMm();
        var along = originalFeed ? layout.sheet().heightMm() : layout.sheet().widthMm();
        boolean originalProduct = layout.productOrientation() == LayoutInput.Orientation.AS_GIVEN;
        var width = originalProduct ? layout.product().widthMm() : layout.product().heightMm();
        var height = originalProduct ? layout.product().heightMm() : layout.product().widthMm();
        if (layout.firstProductXMm().signum() < 0 || layout.firstProductYMm().signum() < 0
                || (layout.columns() > 1 && layout.columnStepMm().compareTo(width) < 0)
                || (layout.rows() > 1 && layout.rowStepMm().compareTo(height) < 0)
                || layout.firstProductXMm().add(layout.groupWidthMm()).compareTo(across) > 0
                || layout.firstProductYMm().add(layout.groupHeightMm()).compareTo(along) > 0) {
            throw new IllegalArgumentException("The grid must fit on the physical sheet without overlap");
        }
    }

    private static boolean same(BigDecimal first, BigDecimal second) {
        return first.compareTo(second) == 0;
    }
}
