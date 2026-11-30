package com.zyumlik.springboot.alphaprintexpress.calculator.v2.core;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.LaminateSpecification.DensityStatus.CONFIRMED;
import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.LaminateSpecification.DensityStatus.ESTIMATED;

/** Weight of finished products, based on their trim area and supplied material densities. */
public final class FinishedOrderMass {
    private static final BigDecimal ROLL_LAYERS = BigDecimal.valueOf(2);
    private static final CalculationIssue INVALID_LAMINATE_DENSITY = new CalculationIssue(
            CalculationIssue.Code.INVALID_VALUE, Optional.of("laminateDensity"), Map.of());

    public record Request(
            BigDecimal widthMm, BigDecimal heightMm, int quantity,
            Optional<PaperDensity> paperDensity, Lamination lamination) {
        public Request {
            Objects.requireNonNull(widthMm, "widthMm");
            Objects.requireNonNull(heightMm, "heightMm");
            Objects.requireNonNull(paperDensity, "paperDensity");
            Objects.requireNonNull(lamination, "lamination");
        }

        public Request(BigDecimal widthMm, BigDecimal heightMm, int quantity,
                       BigDecimal paperGramsPerSquareMetre, Lamination lamination) {
            this(widthMm, heightMm, quantity, Optional.of(new PaperDensity(paperGramsPerSquareMetre, CONFIRMED)),
                    lamination);
        }

        public Request(LayoutInput.ProductSize product, int quantity,
                       BigDecimal paperGramsPerSquareMetre, Lamination lamination) {
            this(product.widthMm(), product.heightMm(), quantity, paperGramsPerSquareMetre, lamination);
        }
    }

    public record PaperDensity(BigDecimal gramsPerSquareMetre, LaminateSpecification.DensityStatus status) {
        public PaperDensity {
            Objects.requireNonNull(gramsPerSquareMetre, "gramsPerSquareMetre");
            Objects.requireNonNull(status, "status");
        }
    }

    public sealed interface Lamination permits NoLamination, RollLamination, PouchLamination {}

    public record NoLamination() implements Lamination {}

    public record RollLamination(Optional<LaminateSpecification> specification, boolean fullCoverageConfirmed)
            implements Lamination {
        public RollLamination {
            Objects.requireNonNull(specification, "specification");
        }

        // Existing callers provide a specification for an already checked production plan.
        public RollLamination(Optional<LaminateSpecification> specification) {
            this(specification, true);
        }
    }

    public record PouchLamination() implements Lamination {}

    public sealed interface Result permits Calculated, InvalidInput {}

    public sealed interface Measurement permits ApplicableMeasurement, NotApplicable {}

    public sealed interface ApplicableMeasurement extends Measurement permits Available, DataUnavailable {}

    public record Available(BigDecimal grams, LaminateSpecification.DensityStatus densityStatus)
            implements ApplicableMeasurement {
        public Available {
            Objects.requireNonNull(grams, "grams");
            Objects.requireNonNull(densityStatus, "densityStatus");
            if (grams.signum() < 0) {
                throw new IllegalArgumentException("Mass must be non-negative");
            }
        }
    }

    public record NotApplicable() implements Measurement {}

    public enum UnavailableReason {
        MISSING_PAPER_DENSITY, MISSING_LAMINATE_SPECIFICATION, MISSING_AREAL_DENSITY, POUCH_MASS_UNSUPPORTED,
        ROLL_COVERAGE_UNCONFIRMED
    }

    public record DataUnavailable(List<UnavailableReason> reasons) implements ApplicableMeasurement {
        public DataUnavailable {
            reasons = List.copyOf(reasons);
            if (reasons.isEmpty()) {
                throw new IllegalArgumentException("At least one unavailability reason is required");
            }
        }

        public DataUnavailable(UnavailableReason reason) {
            this(List.of(reason));
        }
    }

    public static final class Calculated implements Result {
        private final ApplicableMeasurement paper;
        private final Measurement laminate;
        private final ApplicableMeasurement total;

        public Calculated(ApplicableMeasurement paper, Measurement laminate) {
            this.paper = Objects.requireNonNull(paper, "paper");
            this.laminate = Objects.requireNonNull(laminate, "laminate");
            if (paper instanceof DataUnavailable missingPaper && missingPaper.reasons().stream()
                    .anyMatch(reason -> reason != UnavailableReason.MISSING_PAPER_DENSITY)) {
                throw new IllegalArgumentException("Paper mass cannot carry laminate diagnostics");
            }
            if (laminate instanceof DataUnavailable missingLaminate
                    && missingLaminate.reasons().contains(UnavailableReason.MISSING_PAPER_DENSITY)) {
                throw new IllegalArgumentException("Laminate mass cannot carry paper diagnostics");
            }
            this.total = totalOf(paper, laminate);
        }

        public ApplicableMeasurement paper() {
            return paper;
        }

        public Measurement laminate() {
            return laminate;
        }

        public ApplicableMeasurement total() {
            return total;
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof Calculated result && paper.equals(result.paper) && laminate.equals(result.laminate);
        }

        @Override
        public int hashCode() {
            return Objects.hash(paper, laminate);
        }

        @Override
        public String toString() {
            return "Calculated[paper=" + paper + ", laminate=" + laminate + ", total=" + total + "]";
        }

        private static ApplicableMeasurement totalOf(ApplicableMeasurement paper, Measurement laminate) {
            if (paper instanceof DataUnavailable missingPaper) {
                if (laminate instanceof DataUnavailable missingLaminate) {
                    var reasons = new ArrayList<>(missingPaper.reasons());
                    reasons.addAll(missingLaminate.reasons());
                    return new DataUnavailable(reasons);
                }
                return missingPaper;
            }
            if (laminate instanceof DataUnavailable missingLaminate) {
                return missingLaminate;
            }
            if (laminate instanceof Available film) {
                var base = (Available) paper;
                var status = base.densityStatus() == ESTIMATED || film.densityStatus() == ESTIMATED
                        ? ESTIMATED : CONFIRMED;
                return new Available(base.grams().add(film.grams()), status);
            }
            return paper;
        }
    }

    /** A valid paper mass can survive an invalid laminate density. */
    public record InvalidInput(List<CalculationIssue> issues, Optional<Available> paper) implements Result {
        public InvalidInput {
            issues = CalculationIssue.requiredIssues(issues);
            Objects.requireNonNull(paper, "paper");
            if (paper.isPresent() && !issues.equals(List.of(INVALID_LAMINATE_DENSITY))) {
                throw new IllegalArgumentException("Paper mass can accompany only an invalid laminate density");
            }
        }

        public InvalidInput(List<CalculationIssue> issues) {
            this(issues, Optional.empty());
        }
    }

    public Result calculate(Request request) {
        var specification = request.lamination() instanceof RollLamination roll
                ? roll.specification() : Optional.<LaminateSpecification>empty();
        var density = specification.flatMap(LaminateSpecification::arealDensity);
        List<CalculationIssue> issues = new ArrayList<>();
        requirePositive(request.widthMm().signum(), "widthMm", issues);
        requirePositive(request.heightMm().signum(), "heightMm", issues);
        requirePositive(request.quantity(), "quantity", issues);
        request.paperDensity().ifPresent(value ->
                requirePositive(value.gramsPerSquareMetre().signum(), "paperGramsPerSquareMetre", issues));
        boolean canCalculatePaper = issues.isEmpty();
        if (density.filter(value -> value.gramsPerSquareMetre().signum() <= 0).isPresent()) {
            issues.add(INVALID_LAMINATE_DENSITY);
        }
        if (!canCalculatePaper) {
            return new InvalidInput(issues);
        }

        try {
            var trimArea = request.widthMm().multiply(request.heightMm())
                    .multiply(BigDecimal.valueOf(request.quantity())).movePointLeft(6);
            ApplicableMeasurement paper = request.paperDensity().<ApplicableMeasurement>map(value ->
                    new Available(trimArea.multiply(value.gramsPerSquareMetre()), value.status()))
                    .orElseGet(() -> new DataUnavailable(UnavailableReason.MISSING_PAPER_DENSITY));
            if (!issues.isEmpty()) {
                return new InvalidInput(issues, paper instanceof Available available ? Optional.of(available) : Optional.empty());
            }
            if (request.lamination() instanceof NoLamination) {
                return new Calculated(paper, new NotApplicable());
            }
            if (request.lamination() instanceof PouchLamination) {
                return unavailable(paper, UnavailableReason.POUCH_MASS_UNSUPPORTED);
            }
            if (request.lamination() instanceof RollLamination roll && !roll.fullCoverageConfirmed()) {
                var reasons = new ArrayList<UnavailableReason>();
                reasons.add(UnavailableReason.ROLL_COVERAGE_UNCONFIRMED);
                if (density.isEmpty()) {
                    reasons.add(missingRollData(specification));
                }
                return new Calculated(paper, new DataUnavailable(reasons));
            }
            if (density.isEmpty()) {
                return unavailable(paper, missingRollData(specification));
            }

            var characteristic = density.orElseThrow();
            var film = trimArea.multiply(ROLL_LAYERS).multiply(characteristic.gramsPerSquareMetre());
            return new Calculated(paper, new Available(film, characteristic.status()));
        } catch (ArithmeticException outOfRange) {
            issues.add(new CalculationIssue(CalculationIssue.Code.MASS_LIMIT_EXCEEDED, Optional.empty(), Map.of()));
            return new InvalidInput(issues);
        }
    }

    private static UnavailableReason missingRollData(Optional<LaminateSpecification> specification) {
        return specification.isEmpty() ? UnavailableReason.MISSING_LAMINATE_SPECIFICATION
                : UnavailableReason.MISSING_AREAL_DENSITY;
    }

    private static Calculated unavailable(ApplicableMeasurement paper, UnavailableReason reason) {
        return new Calculated(paper, new DataUnavailable(reason));
    }

    private static void requirePositive(int signOrCount, String field, List<CalculationIssue> issues) {
        if (signOrCount <= 0) {
            issues.add(new CalculationIssue(CalculationIssue.Code.INVALID_VALUE, Optional.of(field), Map.of()));
        }
    }
}
