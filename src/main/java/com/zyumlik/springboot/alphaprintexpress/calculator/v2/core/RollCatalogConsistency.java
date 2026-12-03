package com.zyumlik.springboot.alphaprintexpress.calculator.v2.core;

import com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.ProductionPlanner.AvailableRoll;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.TreeMap;

/** Interprets records for the same material before selecting physical candidates. */
public final class RollCatalogConsistency {
    // Preserve the planner's deterministic representation of numerically equivalent rows.
    private static final Comparator<AvailableRoll> DECIMAL_REPRESENTATION = Comparator
            .comparingInt((AvailableRoll row) -> row.material().roll().widthMm().scale())
            .thenComparingInt(row -> row.material().lengthMetres().map(BigDecimal::scale).orElse(0))
            .thenComparingInt(row -> row.material().arealDensity().map(density -> density.gramsPerSquareMetre().scale())
                    .orElse(0));

    private final List<MaterialGroup> groups;

    private RollCatalogConsistency(List<MaterialGroup> groups) {
        this.groups = groups;
    }

    public static RollCatalogConsistency inspect(List<AvailableRoll> rows) {
        var records = new TreeMap<String, List<AvailableRoll>>();
        for (var entry : rows) {
            records.computeIfAbsent(entry.material().roll().materialKey(), key -> new ArrayList<>()).add(entry);
        }
        return new RollCatalogConsistency(records.entrySet().stream()
                .map(group -> compare(group.getKey(), group.getValue())).toList());
    }

    public List<AvailableRoll> agreedRolls() {
        return groups.stream().flatMap(group -> group.agreed().stream()).toList();
    }

    public boolean hasConflicts() {
        return groups.stream().anyMatch(group -> group.agreed().isEmpty());
    }

    List<MaterialGroup> groups() {
        return groups;
    }

    private static MaterialGroup compare(String key, List<AvailableRoll> entries) {
        var first = entries.get(0);
        boolean consistent = entries.stream().allMatch(entry -> first.material().sameCharacteristics(entry.material())
                && first.priority() == entry.priority());
        var agreed = consistent ? entries.stream().min(DECIMAL_REPRESENTATION) : Optional.<AvailableRoll>empty();
        return new MaterialGroup(key, List.copyOf(entries), agreed);
    }

    record MaterialGroup(String key, List<AvailableRoll> entries, Optional<AvailableRoll> agreed) {}
}
