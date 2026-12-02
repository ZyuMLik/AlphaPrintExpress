package com.zyumlik.springboot.alphaprintexpress.calculator.v2.core;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.TreeMap;

/** Plans one order against a single snapshot of the applicable technology settings. */
public final class ProductionPlanner {
    private static final CalculationIssue MISSING_WIDTH_POLICY =
            issue(CalculationIssue.Code.MISSING_SETTING, "lamination.widthPolicy");

    private static final Comparator<Candidate> PRIORITY = Comparator
            .comparingLong((Candidate candidate) -> candidate.outcome().plan().layout().capacity()).reversed()
            .thenComparing(candidate -> candidate.outcome().plan().layout().productOrientation())
            .thenComparingInt(Candidate::feedPriority)
            .thenComparingInt(Candidate::rollPriority);
    // Break ties between numerically equivalent rows without using their catalog order.
    private static final Comparator<AvailableRoll> DECIMAL_REPRESENTATION = Comparator
            .comparingInt((AvailableRoll row) -> row.material().roll().widthMm().scale())
            .thenComparingInt(row -> row.material().lengthMetres().map(BigDecimal::scale).orElse(0))
            .thenComparingInt(row -> row.material().arealDensity().map(density -> density.gramsPerSquareMetre().scale())
                    .orElse(0));

    private final CompatibilityProfile profile;
    private final LayoutEngine cutting;

    public ProductionPlanner(CompatibilityProfile profile) {
        this.profile = profile;
        cutting = new LayoutEngine(profile);
    }

    /** Feed directions are ordered by the profile's priority. The roll catalog is scoped to the selected film family. */
    public record Technology(Optional<List<LayoutInput.Orientation>> laminationFeeds,
                             Optional<List<AvailableRoll>> rollCatalog,
                             Map<OrderCalculator.Film, OrderCalculator.RollWidths> specialWidths) {
        public Technology {
            laminationFeeds = laminationFeeds.map(List::copyOf);
            rollCatalog = rollCatalog.map(List::copyOf);
            specialWidths = Map.copyOf(specialWidths);
            if (specialWidths.keySet().stream().anyMatch(film -> film.specialMaterialKey().isEmpty())) {
                throw new IllegalArgumentException("Only identified special films may use externally approved widths");
            }
            if (laminationFeeds.isPresent()) {
                var feeds = laminationFeeds.orElseThrow();
                if (Set.copyOf(feeds).size() != feeds.size()) {
                    throw new IllegalArgumentException("The profile must rank each permitted feed direction once");
                }
            }
        }

        public Technology(Optional<List<LayoutInput.Orientation>> laminationFeeds,
                          Optional<List<AvailableRoll>> rollCatalog) {
            this(laminationFeeds, rollCatalog, Map.of());
        }
    }

    /** Lower priority values take precedence. Catalog order has no meaning. */
    public record AvailableRoll(LaminateSpecification material, int priority) {
        public AvailableRoll {
            Objects.requireNonNull(material, "material");
        }
    }

    public sealed interface Outcome permits Planned, Failed {}

    public record Planned(OrderCalculator.Plan plan, Optional<LaminateSpecification> productionMaterial,
                          List<CalculationIssue> warnings) implements Outcome {
        public Planned {
            Objects.requireNonNull(plan, "plan");
            Objects.requireNonNull(productionMaterial, "productionMaterial");
            var boundMaterial = plan.productionMaterial();
            if (boundMaterial.isPresent() != productionMaterial.isPresent()
                    || (boundMaterial.isPresent()
                    && !boundMaterial.orElseThrow().sameCharacteristics(productionMaterial.orElseThrow()))) {
                throw new IllegalArgumentException("The specification must match the one bound to the production plan");
            }
            productionMaterial = boundMaterial;
            warnings = List.copyOf(warnings);
        }
    }

    public enum FailureKind { INVALID_INPUT, DATA_UNAVAILABLE, INFEASIBLE }

    public record Failed(FailureKind kind, List<CalculationIssue> issues) implements Outcome {
        public Failed {
            Objects.requireNonNull(kind, "kind");
            issues = CalculationIssue.requiredIssues(issues);
        }
    }

    public record Result(Outcome production, Optional<Outcome> commercial, Optional<CalculationIssue> rollWidthWarning) {
        public Result {
            Objects.requireNonNull(production, "production");
            Objects.requireNonNull(commercial, "commercial");
            Objects.requireNonNull(rollWidthWarning, "rollWidthWarning");
            if (production instanceof Planned planned
                    && planned.plan().lamination().isPresent() != planned.productionMaterial().isPresent()) {
                throw new IllegalArgumentException("A laminated production outcome requires the actual material");
            }
            commercial.ifPresent(outcome -> {
                if (outcome instanceof Planned planned && planned.productionMaterial().isPresent()) {
                    throw new IllegalArgumentException("A commercial outcome cannot carry a production specification");
                }
                if (production instanceof Planned actual && outcome instanceof Planned estimate) {
                    actual.plan().requireSamePlanningContext(estimate.plan());
                }
            });
        }
    }

    public Result plan(OrderCalculator.Request order, Technology technology) {
        Objects.requireNonNull(technology, "technology");
        var invalid = order.invalidInput();
        if (invalid.isPresent()) {
            return rejectOrder(order, new Failed(FailureKind.INVALID_INPUT, invalid.orElseThrow().issues()));
        }
        var request = new Cutting.Request(order.layout(), OptionalInt.of(order.quantity()));
        if (!(order.lamination() instanceof OrderCalculator.RollLamination lamination)) {
            var production = assemble(request, cutting.calculate(request), Optional.empty(), Optional.empty());
            return new Result(production, Optional.empty(), Optional.empty());
        }

        var approvedWidths = lamination.film().specialMaterialKey().isPresent()
                ? Optional.ofNullable(technology.specialWidths().get(lamination.film()))
                : Optional.of(lamination.widths());
        if (approvedWidths.filter(widths -> !widths.matches(lamination.widths())).isPresent()) {
            return rejectOrder(order, new Failed(FailureKind.INVALID_INPUT,
                    List.of(issue(CalculationIssue.Code.INVALID_VALUE, "lamination.widthPolicy"))));
        }

        var approvedWidth = approvedWidths.map(OrderCalculator.RollWidths::productionMm);
        var allowedFeeds = technology.laminationFeeds();
        var feedFailure = feedFailure(allowedFeeds);
        var warning = approvedWidths.isPresent() ? lamination.rollWidthWarning() : Optional.<CalculationIssue>empty();
        var context = new PlanningContext(order, technology, profile, warning);
        var production = approve(planProduction(request, lamination, technology, approvedWidth, feedFailure),
                context, Pricing.PriceBasis.PRODUCTION);
        var commercial = lamination.commercialRollWidthMm().map(width -> {
            if (approvedWidths.isEmpty() || feedFailure.isPresent()) {
                var issues = new ArrayList<CalculationIssue>();
                if (approvedWidths.isEmpty()) {
                    issues.add(MISSING_WIDTH_POLICY);
                }
                feedFailure.ifPresent(failure -> issues.addAll(failure.issues()));
                var commercialWidth = approvedWidths.map(widths -> width);
                var fallback = feedFailure.map(Failed::kind).orElse(FailureKind.DATA_UNAVAILABLE);
                return diagnoseWithoutCandidate(request, commercialWidth, allowedFeeds.orElse(List.of()), fallback, issues);
            }
            var roll = new RollLaminationEngine.Roll("commercial-assumption", width, lamination.film().thicknessMicrons());
            return approve(search(request, lamination.film().surface(), allowedFeeds.orElseThrow(),
                    List.of(new Target(roll, Optional.empty(), 0))), context, Pricing.PriceBasis.COMMERCIAL);
        });
        return new Result(production, commercial, warning);
    }

    private static Outcome approve(Outcome outcome, PlanningContext context, Pricing.PriceBasis basis) {
        if (outcome instanceof Planned planned) {
            var approved = new OrderCalculator.Plan(new PlanApproval(context, basis, planned.plan()));
            return new Planned(approved, planned.productionMaterial(), planned.warnings());
        }
        return outcome;
    }

    private record PlanningContext(OrderCalculator.Request order, Technology technology, CompatibilityProfile profile,
                                   Optional<CalculationIssue> rollWidthWarning) {
        boolean matches(PlanningContext other) {
            return technology == other.technology && order.matchesCalculation(other.order)
                    && profile.widthDeductionMm().compareTo(other.profile.widthDeductionMm()) == 0
                    && profile.heightDeductionMm().compareTo(other.profile.heightDeductionMm()) == 0;
        }
    }

    /** Issued by the planner only for a successful, fully covered layout of the specified variant. */
    static final class PlanApproval {
        private final PlanningContext context;
        private final Pricing.PriceBasis basis;
        private final OrderCalculator.Plan plan;

        private PlanApproval(PlanningContext context, Pricing.PriceBasis basis, OrderCalculator.Plan plan) {
            this.context = context;
            this.basis = basis;
            this.plan = plan;
        }

        OrderCalculator.Plan plan() {
            return plan;
        }

        boolean appliesTo(OrderCalculator.Request request, Pricing.PriceBasis requestedBasis) {
            return basis == requestedBasis && context.order().matchesCalculation(request);
        }

        boolean matchesContext(PlanApproval other) {
            return context.matches(other.context);
        }

        Optional<CalculationIssue> rollWidthWarning() {
            return context.rollWidthWarning();
        }
    }

    private Outcome planProduction(Cutting.Request request, OrderCalculator.RollLamination lamination,
                                   Technology technology, Optional<BigDecimal> approvedWidth,
                                   Optional<Failed> feedFailure) {
        var issues = new ArrayList<CalculationIssue>();
        if (approvedWidth.isEmpty()) {
            issues.add(MISSING_WIDTH_POLICY);
        }
        feedFailure.filter(failure -> failure.kind() == FailureKind.DATA_UNAVAILABLE)
                .ifPresent(failure -> issues.addAll(failure.issues()));
        if (technology.rollCatalog().isEmpty()) {
            issues.add(issue(CalculationIssue.Code.ROLL_CATALOG_UNAVAILABLE, "lamination.rollCatalog"));
        }

        var records = new TreeMap<String, List<AvailableRoll>>();
        for (var entry : technology.rollCatalog().orElse(List.of())) {
            records.computeIfAbsent(entry.material().roll().materialKey(), key -> new ArrayList<>()).add(entry);
        }
        var conflicts = new ArrayList<CalculationIssue>();
        var targets = new ArrayList<Target>();
        var selectedKey = lamination.requestedMaterialKey();
        records.forEach((key, entries) -> {
            if (!selectedKey.map(key::equals)
                    .orElseGet(() -> entries.stream().anyMatch(entry -> matchesFilm(entry.material(), lamination.film())))) {
                return;
            }
            var first = entries.get(0);
            if (entries.stream().anyMatch(entry -> !first.material().sameCharacteristics(entry.material())
                    || first.priority() != entry.priority())) {
                conflicts.add(new CalculationIssue(CalculationIssue.Code.CONFLICTING_ROLL_MATERIAL,
                        Optional.of("lamination.rollCatalog"), Map.of("materialKey", key)));
                return;
            }
            var entry = entries.stream().min(DECIMAL_REPRESENTATION).orElseThrow();
            var material = entry.material();
            if (matchesFilm(material, lamination.film())
                    && approvedWidth.map(width -> width.compareTo(material.roll().widthMm()) == 0).orElse(true)) {
                targets.add(new Target(material.roll(), Optional.of(material), entry.priority()));
            }
        });
        issues.addAll(conflicts);
        var noCompatibleRoll = technology.rollCatalog().isPresent() && targets.isEmpty() && conflicts.isEmpty();
        if (noCompatibleRoll) {
            issues.add(issue(CalculationIssue.Code.NO_COMPATIBLE_ROLL, "lamination.roll"));
        }
        var noFeed = feedFailure.filter(failure -> failure.kind() == FailureKind.INFEASIBLE);
        noFeed.ifPresent(failure -> issues.addAll(failure.issues()));
        var feeds = technology.laminationFeeds().orElse(List.of());
        if (approvedWidth.isEmpty() || feedFailure.isPresent() || targets.isEmpty()) {
            var fallback = noCompatibleRoll || noFeed.isPresent() ? FailureKind.INFEASIBLE : FailureKind.DATA_UNAVAILABLE;
            return diagnoseWithoutCandidate(request, approvedWidth, feeds, fallback, issues);
        }
        var outcome = search(request, lamination.film().surface(), feeds, targets);
        if (issues.isEmpty()) {
            return outcome;
        }
        if (outcome instanceof Planned planned) {
            issues.addAll(planned.warnings());
            return new Planned(planned.plan(), planned.productionMaterial(), issues);
        }
        var failure = (Failed) outcome;
        issues.addAll(failure.issues());
        // Resolving a material conflict cannot change the approved width or the permitted feeds.
        return new Failed(failure.kind(), issues);
    }

    private Failed diagnoseWithoutCandidate(Cutting.Request request, Optional<BigDecimal> approvedWidth,
                                            List<LayoutInput.Orientation> feeds, FailureKind fallback,
                                            List<CalculationIssue> issues) {
        var geometryIssues = new ArrayList<CalculationIssue>();
        if (approvedWidth.isEmpty()) {
            // A lamination band can only narrow the layout area available on the physical sheet.
            if (!(cutting.calculate(request) instanceof Cutting.Infeasible infeasible)) {
                return new Failed(fallback, issues);
            }
            geometryIssues.addAll(infeasible.issues());
        } else {
            var width = approvedWidth.orElseThrow();
            // Without a usable feed list, all orientations form a bound for proving impossibility only.
            var geometryFeeds = feeds.isEmpty() ? List.of(LayoutInput.Orientation.values()) : feeds;
            for (var feed : geometryFeeds) {
                if (!(cutting.calculateInLaminationBand(request, width, feed) instanceof Cutting.Infeasible infeasible)) {
                    return new Failed(fallback, issues);
                }
                geometryIssues.addAll(infeasible.issues());
            }
        }
        issues.addAll(geometryIssues.stream().distinct().toList());
        return new Failed(FailureKind.INFEASIBLE, issues);
    }

    private static boolean matchesFilm(LaminateSpecification material, OrderCalculator.Film film) {
        return material.surface() == film.surface() && material.roll().thicknessMicrons() == film.thicknessMicrons();
    }

    private static Optional<Failed> feedFailure(Optional<List<LayoutInput.Orientation>> allowedFeeds) {
        if (allowedFeeds.isEmpty()) {
            return Optional.of(new Failed(FailureKind.DATA_UNAVAILABLE,
                    List.of(issue(CalculationIssue.Code.MISSING_SETTING, "lamination.feedOrientation"))));
        }
        if (allowedFeeds.orElseThrow().isEmpty()) {
            return Optional.of(new Failed(FailureKind.INFEASIBLE,
                    List.of(issue(CalculationIssue.Code.FEED_ORIENTATION_UNSUPPORTED, "lamination.feedOrientation"))));
        }
        return Optional.empty();
    }

    private Outcome search(Cutting.Request request, LaminateSpecification.Surface surface,
                           List<LayoutInput.Orientation> feeds, List<Target> targets) {
        var candidates = new ArrayList<Candidate>();
        var failures = new ArrayList<Failed>();
        for (int feedPriority = 0; feedPriority < feeds.size(); feedPriority++) {
            var feed = feeds.get(feedPriority);
            for (var target : targets) {
                var layout = cutting.calculateInLaminationBand(request, target.roll().widthMm(), feed);
                var pass = new OrderCalculator.RollPass(target.roll(), surface, feed);
                var outcome = assemble(request, layout, Optional.of(pass), target.material());
                if (outcome instanceof Planned planned) {
                    candidates.add(new Candidate(planned, feedPriority, target.priority()));
                } else {
                    failures.add((Failed) outcome);
                }
            }
        }
        if (candidates.isEmpty()) {
            return combinedFailure(failures);
        }
        candidates.sort(PRIORITY);
        if (candidates.size() > 1 && PRIORITY.compare(candidates.get(0), candidates.get(1)) == 0) {
            return new Failed(FailureKind.DATA_UNAVAILABLE,
                    List.of(issue(CalculationIssue.Code.AMBIGUOUS_ROLL_PRIORITY, "lamination.rollPriority")));
        }
        return candidates.get(0).outcome();
    }

    private static Outcome assemble(Cutting.Request request, Cutting.Result result, Optional<OrderCalculator.RollPass> pass,
                                    Optional<LaminateSpecification> material) {
        if (result instanceof Cutting.InvalidInput invalid) {
            return new Failed(FailureKind.INVALID_INPUT, invalid.issues());
        }
        if (result instanceof Cutting.DataUnavailable unavailable) {
            return new Failed(FailureKind.DATA_UNAVAILABLE, unavailable.issues());
        }
        if (result instanceof Cutting.Infeasible infeasible) {
            return new Failed(FailureKind.INFEASIBLE, infeasible.issues());
        }
        var layout = (Cutting.Success) result;
        try {
            var plan = new OrderCalculator.Plan(layout.layout(), request.quantity().orElseThrow(),
                    layout.requiredSheets().orElseThrow(), pass, material);
            return new Planned(plan, material, layout.warnings());
        } catch (OrderCalculator.Plan.CoverageRejected e) {
            if (e.result() instanceof RollLaminationEngine.InvalidInput invalid) {
                return new Failed(FailureKind.INVALID_INPUT, invalid.issues());
            }
            if (e.result() instanceof RollLaminationEngine.CoverageReviewRequired review) {
                return new Failed(FailureKind.INFEASIBLE, List.of(review.warning()));
            }
            return new Failed(FailureKind.INFEASIBLE,
                    List.of(issue(CalculationIssue.Code.INCOMPLETE_LAMINATION_COVERAGE, "layout")));
        }
    }

    private static Failed combinedFailure(List<Failed> failures) {
        var kind = failures.stream().map(Failed::kind).min(Comparator.naturalOrder()).orElseThrow();
        var issues = failures.stream().flatMap(failure -> failure.issues().stream()).distinct()
                .sorted(Comparator.comparing(CalculationIssue::code).thenComparing(issue -> issue.field().orElse("")))
                .toList();
        return new Failed(kind, issues);
    }

    private static CalculationIssue issue(CalculationIssue.Code code, String field) {
        return new CalculationIssue(code, Optional.of(field), Map.of());
    }

    private static Result rejectOrder(OrderCalculator.Request order, Failed failure) {
        return new Result(failure, order.commercialRollWidthMm().map(width -> failure), Optional.empty());
    }

    private record Target(RollLaminationEngine.Roll roll, Optional<LaminateSpecification> material, int priority) {}

    private record Candidate(Planned outcome, int feedPriority, int rollPriority) {}
}
