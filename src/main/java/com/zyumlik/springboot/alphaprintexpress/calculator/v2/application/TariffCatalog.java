package com.zyumlik.springboot.alphaprintexpress.calculator.v2.application;

import com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.CalculationIssue;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.Pricing;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.TariffContext;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

/** Detached price rows for one price list, including unresolved candidates. */
public record TariffCatalog(
        TariffContext.Type type,
        List<PaperRate> paper,
        List<PrintingRate> printing,
        List<FilmRate> lamination,
        List<FinishingRate> finishing,
        boolean printingLoaded,
        boolean laminationLoaded,
        boolean finishingLoaded) {
    public TariffCatalog {
        Objects.requireNonNull(type, "type");
        paper = List.copyOf(paper);
        printing = List.copyOf(printing);
        lamination = List.copyOf(lamination);
        finishing = List.copyOf(finishing);
        if ((!printingLoaded && !printing.isEmpty()) || (!laminationLoaded && !lamination.isEmpty())
                || (!finishingLoaded && !finishing.isEmpty())) {
            throw new IllegalArgumentException("Unread sources cannot contain tariff rows");
        }
    }

    public TariffCatalog(TariffContext.Type type, List<PaperRate> paper, List<PrintingRate> printing,
                         List<FilmRate> lamination, List<FinishingRate> finishing, boolean laminationLoaded,
                         boolean finishingLoaded) {
        this(type, paper, printing, lamination, finishing, true, laminationLoaded, finishingLoaded);
    }

    private record MatchKey(String field, String value) {}

    public record PaperRate(
            String rowKey, String name, int densityGramsPerSquareMetre, String formatLabel,
            TariffContext.Rate perSheet) {}

    public record PrintingRate(
            String rowKey, String legacyChroma, Optional<TariffContext.PrintSide> side,
            List<TariffContext.Tier> tiers, TariffContext.Rate agencyPerSheet) {
        public PrintingRate {
            tiers = List.copyOf(tiers);
        }
    }

    public record FilmRate(String rowKey, String name, int thicknessMicrons, List<TariffContext.Tier> tiers) {
        public FilmRate {
            tiers = List.copyOf(tiers);
        }
    }

    public record FinishingRate(
            String rowKey, String name, String serviceType, Optional<Pricing.Operation> operation,
            Optional<TariffContext.Rate> rate) {}

    public static Optional<String> paperMaterialName(List<PaperRate> rows, TariffLookup.PaperPosition position) {
        var matching = rows.stream().filter(row -> position.key().equals(row.rowKey())).limit(2).toList();
        return matching.size() == 1 ? Optional.ofNullable(matching.get(0).name()).filter(name -> !name.isBlank())
                : Optional.empty();
    }

    public static boolean isPaperExpectationMismatch(CalculationIssue issue) {
        return issue.code() == CalculationIssue.Code.INVALID_VALUE && issue.field().filter("paper"::equals).isPresent()
                && ("true".equals(issue.parameters().get("nameMismatch"))
                        || "true".equals(issue.parameters().get("densityMismatch")));
    }

    /** Matches exact choices only. The catalog remains available when a choice needs clarification. */
    public TariffLookup lookup(TariffLookup.Query query) {
        return lookup(query, false);
    }

    /** Resolves exact rows for both plans; quantity-tier validation belongs to the price calculation. */
    public TariffLookup lookupForPricing(TariffLookup.Query query) {
        return lookup(query, true);
    }

    private TariffLookup lookup(TariffLookup.Query query, boolean forPricing) {
        if (type != query.type()) {
            throw new IllegalArgumentException("The query and catalog must use the same price list");
        }

        List<CalculationIssue> issues = new ArrayList<>();
        var paperRate = selectPaper(query.paper(), issues);
        paperRate.ifPresent(row -> validateRate(row.rowKey(), row.perSheet(), "paper", issues));

        Map<TariffContext.PrintSide, List<TariffContext.Tier>> printingRates = new EnumMap<>(TariffContext.PrintSide.class);
        var impressions = query.chroma().impressions();
        if (printingLoaded) {
            for (var side : TariffContext.PrintSide.values()) {
                if (!impressions.containsKey(side)) {
                    continue;
                }
                var match = unique(printing.stream().filter(row -> row.side().orElse(null) == side).toList(),
                        PrintingRate::rowKey, new MatchKey("chroma", side.name()), issues);
                match.ifPresent(row -> {
                    var tiers = type == TariffContext.Type.AGENCY
                            ? List.of(new TariffContext.Tier(forPricing ? 1000 : 1, row.agencyPerSheet()))
                            : row.tiers();
                    if (!forPricing) {
                        tiers.forEach(tier -> validateRate(row.rowKey(), tier.perSheet(), "chroma", issues));
                    }
                    printingRates.put(side, tiers);
                });
            }
        } else if (!impressions.isEmpty()) {
            issues.add(sourceNotLoaded("chroma"));
        }

        List<TariffContext.Tier> filmTiers = List.of();
        if (query.film().isPresent()) {
            if (laminationLoaded) {
                var choice = query.film().orElseThrow();
                filmTiers = unique(lamination.stream()
                                .filter(row -> choice.name().equals(row.name())
                                        && choice.thicknessMicrons() == row.thicknessMicrons())
                                .toList(), FilmRate::rowKey, new MatchKey("lamination", choice.name() + " / "
                                + choice.thicknessMicrons()), issues)
                        .map(row -> {
                            if (!forPricing) {
                                row.tiers().forEach(tier -> validateRate(row.rowKey(), tier.perSheet(), "lamination", issues));
                            }
                            return row.tiers();
                        }).orElseGet(List::of);
            } else {
                issues.add(sourceNotLoaded("lamination"));
            }
        }

        Map<Pricing.Operation, TariffContext.Rate> finishingRates = new EnumMap<>(Pricing.Operation.class);
        if (finishingLoaded) {
            for (var operation : query.finishing()) {
                String field = "operations." + operation.name();
                var match = unique(finishing.stream().filter(row -> row.operation().orElse(null) == operation).toList(),
                        FinishingRate::rowKey, new MatchKey(field, operation.name()), issues);
                match.ifPresent(row -> {
                    if (row.rate().isEmpty()) {
                        issues.add(new CalculationIssue(CalculationIssue.Code.INVALID_RATE,
                                Optional.of(field), Map.of("rowKey", row.rowKey())));
                    } else {
                        var rate = row.rate().orElseThrow();
                        validateRate(row.rowKey(), rate, field, issues);
                        finishingRates.put(operation, rate);
                    }
                });
            }
        } else if (!query.finishing().isEmpty()) {
            issues.add(sourceNotLoaded("operations"));
        }

        var resolvedPaper = paperRate.map(row -> new Pricing.Paper(row.rowKey(), row.densityGramsPerSquareMetre()));
        if (!issues.isEmpty()) {
            return new TariffLookup.Unavailable(
                    new Pricing.DataUnavailable(issues, Optional.empty(), Optional.empty()), Optional.of(this),
                    resolvedPaper);
        }

        var selectedPaper = paperRate.orElseThrow();
        var selectedPosition = resolvedPaper.orElseThrow();
        var selection = forPricing ? Optional.of(new TariffContext.Selection(selectedPosition,
                query.film().map(value -> new TariffContext.FilmSelection(value.name(), value.thicknessMicrons()))))
                : Optional.<TariffContext.Selection>empty();
        var context = new TariffContext(type, selectedPaper.perSheet(), printingRates, filmTiers, finishingRates, selection);
        return new TariffLookup.Found(this, selectedPosition, context);
    }

    private Optional<PaperRate> selectPaper(TariffLookup.PaperSelection selection, List<CalculationIssue> issues) {
        if (selection instanceof TariffLookup.PaperPosition position) {
            var candidate = unique(paper.stream().filter(row -> position.key().equals(row.rowKey())).toList(),
                    PaperRate::rowKey, new MatchKey("paper", position.key()), issues);
            if (candidate.isPresent()) {
                var row = candidate.orElseThrow();
                if (row.densityGramsPerSquareMetre() <= 0) {
                    issues.add(new CalculationIssue(CalculationIssue.Code.INVALID_VALUE, Optional.of("paper"),
                            Map.of("rowKey", row.rowKey(), "densityGramsPerSquareMetre",
                                    Integer.toString(row.densityGramsPerSquareMetre()))));
                    return Optional.empty();
                }
                if (row.name() == null || row.name().isBlank()) {
                    issues.add(new CalculationIssue(CalculationIssue.Code.INVALID_VALUE, Optional.of("paper"),
                            Map.of("rowKey", row.rowKey())));
                    return Optional.empty();
                }
                boolean nameMismatch = position.name().filter(name -> !name.equals(row.name())).isPresent();
                boolean densityMismatch = position.densityGramsPerSquareMetre().isPresent()
                        && position.densityGramsPerSquareMetre().getAsInt() != row.densityGramsPerSquareMetre();
                if (nameMismatch || densityMismatch) {
                    issues.add(new CalculationIssue(CalculationIssue.Code.INVALID_VALUE, Optional.of("paper"),
                            Map.of("rowKey", row.rowKey(), "nameMismatch", Boolean.toString(nameMismatch),
                                    "densityMismatch", Boolean.toString(densityMismatch))));
                    return Optional.empty();
                }
            }
            return candidate;
        }
        var choice = (TariffLookup.PaperChoice) selection;
        return unique(paper.stream()
                        .filter(row -> choice.name().equals(row.name())
                                && choice.densityGramsPerSquareMetre() == row.densityGramsPerSquareMetre())
                        .toList(), PaperRate::rowKey, new MatchKey("paper", choice.name() + " / "
                        + choice.densityGramsPerSquareMetre()), issues);
    }

    private static CalculationIssue sourceNotLoaded(String field) {
        return new CalculationIssue(CalculationIssue.Code.RATE_SOURCE_NOT_LOADED, Optional.of(field), Map.of());
    }

    // Tiered rate keys include the original tariff column, including Agency's printing column 1000.
    private static void validateRate(String rowKey, TariffContext.Rate rate, String field, List<CalculationIssue> issues) {
        if (rate.rubles().signum() < 0) {
            issues.add(new CalculationIssue(CalculationIssue.Code.INVALID_RATE, Optional.of(field),
                    Map.of("rowKey", rowKey, "rateKey", rate.key(), "rubles", rate.rubles().toPlainString())));
        }
    }

    private static <T> Optional<T> unique(
            List<T> candidates, Function<T, String> rowKey, MatchKey key, List<CalculationIssue> issues) {
        if (candidates.size() == 1) {
            return Optional.of(candidates.get(0));
        }
        if (candidates.isEmpty()) {
            issues.add(new CalculationIssue(CalculationIssue.Code.MISSING_RATE, Optional.of(key.field()),
                    Map.of("requested", key.value())));
        } else {
            String keys = candidates.stream().map(rowKey).sorted().collect(Collectors.joining(","));
            issues.add(new CalculationIssue(CalculationIssue.Code.AMBIGUOUS_RATE, Optional.of(key.field()),
                    Map.of("requested", key.value(), "candidateKeys", keys)));
        }
        return Optional.empty();
    }
}
