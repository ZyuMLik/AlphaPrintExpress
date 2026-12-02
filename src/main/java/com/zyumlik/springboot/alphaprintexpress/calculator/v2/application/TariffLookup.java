package com.zyumlik.springboot.alphaprintexpress.calculator.v2.application;

import com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.CalculationIssue;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.OrderCalculator;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.Pricing;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.PricingEngine;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.TariffContext;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;

public sealed interface TariffLookup permits TariffLookup.Found, TariffLookup.Unavailable {
    sealed interface PreparedQuery permits Query, Unavailable {}

    record Query(
            TariffContext.Type type,
            PaperSelection paper,
            Pricing.Chroma chroma,
            Optional<FilmChoice> film,
            Set<Pricing.Operation> finishing) implements PreparedQuery {
        public Query {
            Objects.requireNonNull(type, "type");
            Objects.requireNonNull(paper, "paper");
            Objects.requireNonNull(chroma, "chroma");
            Objects.requireNonNull(film, "film");
            finishing = Set.copyOf(finishing);
        }

        /** Resolves the exact film selection before reading a catalog. */
        public static PreparedQuery forPricing(TariffContext.Type type, PaperSelection paper, Pricing.Chroma chroma,
                                               OrderCalculator.Lamination lamination, Set<Pricing.Operation> finishing,
                                               PricingEngine.Settings settings) {
            Objects.requireNonNull(lamination, "lamination");
            Objects.requireNonNull(settings, "settings");
            if (lamination instanceof OrderCalculator.RollLamination roll) {
                var selection = settings.resolveFilmTariff(roll.film());
                if (selection.isEmpty()) {
                    var issue = new CalculationIssue(CalculationIssue.Code.MISSING_SETTING,
                            Optional.of("lamination.tariffName"), Map.of());
                    return new Unavailable(new Pricing.DataUnavailable(List.of(issue), Optional.empty(),
                            Optional.empty()), Optional.empty());
                }
                var resolved = selection.orElseThrow();
                return new Query(type, paper, chroma,
                        Optional.of(new FilmChoice(resolved.tariffName(), resolved.thicknessMicrons())), finishing);
            }
            return new Query(type, paper, chroma, Optional.empty(), finishing);
        }
    }

    sealed interface PaperSelection permits PaperChoice, PaperPosition {}

    record PaperChoice(String name, int densityGramsPerSquareMetre) implements PaperSelection {
        public PaperChoice {
            Objects.requireNonNull(name, "name");
            if (densityGramsPerSquareMetre <= 0) {
                throw new IllegalArgumentException("densityGramsPerSquareMetre must be positive");
            }
        }
    }

    /** A canonical key from the price list, with optional exact checks on the selected row. */
    record PaperPosition(String key, Optional<String> name, OptionalInt densityGramsPerSquareMetre)
            implements PaperSelection {
        private static final String PREFIX = "paper_prices:";

        public PaperPosition {
            Objects.requireNonNull(key, "key");
            Objects.requireNonNull(name, "name");
            Objects.requireNonNull(densityGramsPerSquareMetre, "densityGramsPerSquareMetre");
            if (!key.startsWith(PREFIX)) {
                throw new IllegalArgumentException("Expected a paper_prices key");
            }
            int id;
            try {
                id = Integer.parseInt(key.substring(PREFIX.length()));
            } catch (NumberFormatException invalid) {
                throw new IllegalArgumentException("Paper position ID must fit a positive int", invalid);
            }
            if (id <= 0 || !key.equals(PREFIX + id)) {
                throw new IllegalArgumentException("Paper position ID must be a canonical positive integer");
            }
            if (densityGramsPerSquareMetre.isPresent() && densityGramsPerSquareMetre.getAsInt() <= 0) {
                throw new IllegalArgumentException("densityGramsPerSquareMetre must be positive");
            }
        }

        public PaperPosition(String key) {
            this(key, Optional.empty(), OptionalInt.empty());
        }
    }

    record FilmChoice(String name, int thicknessMicrons) {
        public FilmChoice {
            Objects.requireNonNull(name, "name");
            if (thicknessMicrons <= 0) {
                throw new IllegalArgumentException("thicknessMicrons must be positive");
            }
        }
    }

    record Found(TariffCatalog catalog, Pricing.Paper paper, TariffContext context) implements TariffLookup {}

    /** Paper can be resolved even when a rate is unavailable, but only from a successfully read snapshot. */
    record Unavailable(Pricing.DataUnavailable outcome, Optional<TariffCatalog> catalog, Optional<Pricing.Paper> paper)
            implements TariffLookup, PreparedQuery {
        public Unavailable {
            Objects.requireNonNull(outcome, "outcome");
            Objects.requireNonNull(catalog, "catalog");
            Objects.requireNonNull(paper, "paper");
            if (catalog.isEmpty() && paper.isPresent()) {
                throw new IllegalArgumentException("Resolved paper requires a read tariff catalog");
            }
        }

        public Unavailable(Pricing.DataUnavailable outcome, Optional<TariffCatalog> catalog) {
            this(outcome, catalog, Optional.empty());
        }
    }
}
