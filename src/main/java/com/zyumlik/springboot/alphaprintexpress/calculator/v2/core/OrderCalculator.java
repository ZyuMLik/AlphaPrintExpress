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

    record Film(LaminateSpecification.Surface surface, int thicknessMicrons) {
        private static final BigDecimal BASE_WIDTH_MM = BigDecimal.valueOf(330);
        private static final BigDecimal NARROW_WIDTH_MM = BigDecimal.valueOf(305);

        public Film {
            Objects.requireNonNull(surface, "surface");
            if (thicknessMicrons != 32 && thicknessMicrons != 75 && thicknessMicrons != 125 && thicknessMicrons != 250) {
                throw new IllegalArgumentException("Unsupported roll lamination thickness");
            }
        }

        public BigDecimal productionRollWidthMm() {
            return switch (thicknessMicrons) {
                case 32, 75 -> BASE_WIDTH_MM;
                default -> NARROW_WIDTH_MM;
            };
        }
    }

    /** Empty requested width uses the Standard policy. An explicit width is a Pro selection. */
    record RollLamination(
            Film film,
            Optional<BigDecimal> requestedRollWidthMm,
            Optional<LaminateSpecification> productionMaterial) implements Lamination {
        public RollLamination {
            Objects.requireNonNull(film, "film");
            Objects.requireNonNull(requestedRollWidthMm, "requestedRollWidthMm");
            Objects.requireNonNull(productionMaterial, "productionMaterial");
            if (requestedRollWidthMm.isPresent()) {
                var width = requestedRollWidthMm.orElseThrow();
                if (!same(width, Film.BASE_WIDTH_MM) && !same(width, film.productionRollWidthMm())) {
                    throw new IllegalArgumentException("The requested roll width is unavailable for this thickness");
                }
            }
            if (productionMaterial.isPresent()) {
                var spec = productionMaterial.orElseThrow();
                if (spec.surface() != film.surface() || spec.roll().thicknessMicrons() != film.thicknessMicrons()
                        || !same(spec.roll().widthMm(), film.productionRollWidthMm())) {
                    throw new IllegalArgumentException("The production material must match the selected film and actual roll width");
                }
            }
        }

        public Optional<BigDecimal> commercialRollWidthMm() {
            if (same(film.productionRollWidthMm(), Film.BASE_WIDTH_MM)) {
                return Optional.empty();
            }
            return requestedRollWidthMm.or(() -> Optional.of(Film.BASE_WIDTH_MM))
                    .filter(width -> same(width, Film.BASE_WIDTH_MM));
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

        public Plan(Layout layout, int quantity, int requiredSheets, Optional<RollPass> rollPass) {
            this.layout = Objects.requireNonNull(layout, "layout");
            Objects.requireNonNull(rollPass, "rollPass");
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
                if (new RollLaminationEngine().calculate(request) instanceof RollLaminationEngine.Success success) {
                    return success.plan();
                }
                throw new IllegalArgumentException("The roll must fully cover the layout");
            });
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
            requireCompatibleVariant(request, production, roll.map(value -> value.film().productionRollWidthMm()));
            commercial.ifPresent(value -> requireCompatibleVariant(request, value, commercialWidth));
            if (production instanceof Planned planned && roll.isPresent()) {
                roll.orElseThrow().productionMaterial().ifPresent(spec -> {
                    var actualRoll = planned.plan().lamination().orElseThrow().roll();
                    if (!spec.roll().materialKey().equals(actualRoll.materialKey())) {
                        throw new IllegalArgumentException("The selected production material must match the actual roll");
                    }
                });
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
            return request.commercialRollWidthMm().map(width -> {
                var roll = (RollLamination) request.lamination();
                return new CalculationIssue(CalculationIssue.Code.COMMERCIAL_ASSUMPTION, Optional.of("lamination"),
                        Map.of("assumedWidthMm", width.toPlainString(),
                                "actualWidthMm", roll.film().productionRollWidthMm().toPlainString()));
            });
        }

        /** Price availability has no effect on mass. Roll mass requires a covered production grid. */
        public FinishedOrderMass.Result mass() {
            FinishedOrderMass.Lamination lamination = new FinishedOrderMass.NoLamination();
            if (request.lamination() instanceof RollLamination roll) {
                lamination = new FinishedOrderMass.RollLamination(roll.productionMaterial(), production instanceof Planned);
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
