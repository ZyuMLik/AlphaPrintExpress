package com.zyumlik.springboot.alphaprintexpress.calculator.v2.application;

import com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.Pricing;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.TariffContext;

import java.util.Objects;
import java.util.Optional;
import java.util.Set;

public sealed interface TariffLookup permits TariffLookup.Found, TariffLookup.Unavailable {
    record Query(
            TariffContext.Type type,
            PaperChoice paper,
            Pricing.Chroma chroma,
            Optional<FilmChoice> film,
            Set<Pricing.Operation> finishing) {
        public Query {
            Objects.requireNonNull(type, "type");
            Objects.requireNonNull(paper, "paper");
            Objects.requireNonNull(chroma, "chroma");
            Objects.requireNonNull(film, "film");
            finishing = Set.copyOf(finishing);
        }
    }

    record PaperChoice(String name, int densityGramsPerSquareMetre) {
        public PaperChoice {
            Objects.requireNonNull(name, "name");
            if (densityGramsPerSquareMetre <= 0) {
                throw new IllegalArgumentException("densityGramsPerSquareMetre must be positive");
            }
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

    record Unavailable(Pricing.DataUnavailable outcome, Optional<TariffCatalog> catalog) implements TariffLookup {}
}
