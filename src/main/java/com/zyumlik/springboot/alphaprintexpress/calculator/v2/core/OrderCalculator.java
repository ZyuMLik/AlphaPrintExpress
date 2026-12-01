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
            operationsPerProduct = Map.copyOf(operationsPerProduct);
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

        public Film {
            Objects.requireNonNull(surface, "surface");
            Objects.requireNonNull(specialMaterialKey, "specialMaterialKey");
            if (thicknessMicrons <= 0) {
                throw new IllegalArgumentException("Roll lamination thickness must be positive");
            }
            if (specialMaterialKey.filter(String::isBlank).isPresent()) {
                throw new IllegalArgumentException("A special material key must not be blank");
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
            return switch (thicknessMicrons) {
                case 32, 75 -> BASE_WIDTH_MM;
                case 125, 250 -> NARROW_WIDTH_MM;
                default -> throw new IllegalArgumentException("A width policy is required for this film thickness");
            };
        }

        private RollWidths standardWidths() {
            return new RollWidths(BASE_WIDTH_MM, productionRollWidthMm());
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
            if (film.specialMaterialKey().isEmpty() && !film.standardWidths().matches(widths)) {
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
            this(film, requestedRollWidthMm, productionMaterial, film.standardWidths());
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

        public Plan(Layout layout, int quantity, int requiredSheets, Optional<RollPass> rollPass) {
            this(layout, quantity, requiredSheets, rollPass, Optional.empty());
        }

        public Plan(Layout layout, int quantity, int requiredSheets, Optional<RollPass> rollPass,
                    Optional<LaminateSpecification> productionMaterial) {
            this.layout = Objects.requireNonNull(layout, "layout");
            Objects.requireNonNull(rollPass, "rollPass");
            this.productionMaterial = Objects.requireNonNull(productionMaterial, "productionMaterial");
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

    record Planned(Plan plan, Price price) implements Variant {
        public Planned {
            Objects.requireNonNull(plan, "plan");
            Objects.requireNonNull(price, "price");
            if (price instanceof Priced priced && priced.plan() != plan) {
                throw new IllegalArgumentException("The price must belong to this plan");
            }
        }
    }

    record NoPlan(List<CalculationIssue> issues) implements Variant {
        public NoPlan {
            issues = CalculationIssue.requiredIssues(issues);
        }
    }

    sealed interface Price permits Priced, Unpriced {}

    record Priced(Plan plan, AvailableTariffs tariffs, Pricing.PriceTotals totals) implements Price {
        public Priced {
            Objects.requireNonNull(plan, "plan");
            Objects.requireNonNull(tariffs, "tariffs");
            Objects.requireNonNull(totals, "totals");
        }
    }

    record Unpriced(List<CalculationIssue> issues) implements Price {
        public Unpriced {
            issues = CalculationIssue.requiredIssues(issues);
        }
    }

    /** Each variant shares the request's tariff snapshot and retains its own plan and price outcome. */
    record Result(Request request, Variant production, Optional<Variant> commercial) {
        public Result {
            Objects.requireNonNull(request, "request");
            Objects.requireNonNull(production, "production");
            Objects.requireNonNull(commercial, "commercial");
            var roll = request.lamination() instanceof RollLamination selection ? Optional.of(selection)
                    : Optional.<RollLamination>empty();
            var commercialWidth = request.commercialRollWidthMm();
            if (commercial.isPresent() != commercialWidth.isPresent()) {
                throw new IllegalArgumentException("The commercial outcome must match the applicable roll policy");
            }
            requireCompatibleVariant(request, production, roll.map(value -> value.widths().productionMm()));
            commercial.ifPresent(value -> {
                requireCompatibleVariant(request, value, commercialWidth);
                if (value instanceof Planned planned && planned.plan().productionMaterial().isPresent()) {
                    throw new IllegalArgumentException("A commercial plan cannot carry a production specification");
                }
            });
            if (production instanceof Planned planned && roll.isPresent()) {
                var selection = roll.orElseThrow();
                var actualRoll = planned.plan().lamination().orElseThrow().roll();
                var selectedKey = selection.requestedMaterialKey();
                if (selectedKey.filter(key -> !key.equals(actualRoll.materialKey())).isPresent()) {
                    throw new IllegalArgumentException("The selected production material must match the actual roll");
                }
            }
            var invalid = request.invalidInput();
            if (invalid.isPresent()) {
                var unpriced = new Unpriced(invalid.orElseThrow().issues());
                production = withoutPrice(production, unpriced);
                commercial = commercial.map(variant -> withoutPrice(variant, unpriced));
            }
        }

        /** A commercial price is indicative when the production variant has no plan. */
        public Optional<Pricing.PriceTotals> selectedTotals() {
            if (!(production instanceof Planned)) {
                return Optional.empty();
            }
            return switch (request.requestedPriceBasis()) {
                case PRODUCTION -> totalsOf(production);
                case COMMERCIAL -> commercial.flatMap(OrderCalculator::totalsOf);
            };
        }

        public Optional<CalculationIssue> rollWidthWarning() {
            return request.lamination() instanceof RollLamination roll ? roll.rollWidthWarning() : Optional.empty();
        }

        /** Price availability has no effect on mass. Roll mass requires a covered production grid. */
        public FinishedOrderMass.Result mass() {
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
    }

    private static Optional<Pricing.PriceTotals> totalsOf(Variant variant) {
        if (variant instanceof Planned planned && planned.price() instanceof Priced priced) {
            return Optional.of(priced.totals());
        }
        return Optional.empty();
    }

    private static Variant withoutPrice(Variant variant, Unpriced unpriced) {
        if (variant instanceof Planned planned && planned.price() instanceof Priced) {
            return new Planned(planned.plan(), unpriced);
        }
        return variant;
    }

    private static void requireCompatibleVariant(Request request, Variant variant, Optional<BigDecimal> rollWidth) {
        if (!(variant instanceof Planned planned)) {
            return;
        }
        if (planned.price() instanceof Priced priced && priced.tariffs() != request.tariffs()) {
            throw new IllegalArgumentException("Each price must use the order's shared tariff snapshot");
        }
        var plan = planned.plan();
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
