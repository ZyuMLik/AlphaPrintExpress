package com.zyumlik.springboot.alphaprintexpress.calculator.v2.core;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Rates for the selected price list, before selecting quantity tiers for a layout. */
public record TariffContext(
        Type type,
        Rate paperPerSheet,
        Map<PrintSide, List<Tier>> printing,
        List<Tier> lamination,
        Map<Pricing.Operation, Rate> finishing) {
    public TariffContext {
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(paperPerSheet, "paperPerSheet");
        Map<PrintSide, List<Tier>> tiersBySide = new HashMap<>();
        printing.forEach((side, tiers) -> tiersBySide.put(side, List.copyOf(tiers)));
        printing = Map.copyOf(tiersBySide);
        lamination = List.copyOf(lamination);
        finishing = Map.copyOf(finishing);
    }

    public enum Type {
        STANDARD, AGENCY
    }

    public enum PrintSide {
        COLOR, MONOCHROME
    }

    public record Rate(String key, BigDecimal rubles) {
        public Rate {
            Objects.requireNonNull(key, "key");
            Objects.requireNonNull(rubles, "rubles");
        }
    }

    public record Tier(int minimumSheets, Rate perSheet) {
        public Tier {
            Objects.requireNonNull(perSheet, "perSheet");
        }
    }
}
