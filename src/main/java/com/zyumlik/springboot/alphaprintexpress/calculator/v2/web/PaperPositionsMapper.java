package com.zyumlik.springboot.alphaprintexpress.calculator.v2.web;

import com.zyumlik.springboot.alphaprintexpress.calculator.v2.application.PaperPositionSource.Row;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.application.ReferenceDataUnavailable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.TreeMap;

final class PaperPositionsMapper {
    PaperPositionsDto map(List<Row> rows) {
        if (rows == null) {
            throw new ReferenceDataUnavailable(ReferenceDataUnavailable.Source.PAPER);
        }
        var groups = new TreeMap<String, TreeMap<Integer, List<Row>>>();
        var ids = new HashSet<Integer>();
        for (var row : rows) {
            if (row == null || row.id() <= 0 || !ids.add(row.id()) || row.name() == null
                    || row.name().isBlank() || row.densityGsm() <= 0) {
                // A partly valid snapshot would hide a missing choice from the browser.
                throw new ReferenceDataUnavailable(ReferenceDataUnavailable.Source.PAPER);
            }
            groups.computeIfAbsent(row.name(), ignored -> new TreeMap<>())
                    .computeIfAbsent(row.densityGsm(), ignored -> new ArrayList<>()).add(row);
        }
        var materials = groups.entrySet().stream().map(material -> new PaperPositionsDto.Material(material.getKey(),
                material.getValue().entrySet().stream().map(group -> density(group.getKey(), group.getValue())).toList()));
        return new PaperPositionsDto(materials.toList());
    }

    private static PaperPositionsDto.Density density(int density, List<Row> rows) {
        var labels = rows.stream().map(PaperPositionsMapper::formatLabel)
                .map(label -> label == null ? null : label.strip().toUpperCase(Locale.ROOT)).distinct().toList();
        boolean ambiguous = rows.size() > 1;
        boolean requiresReview = ambiguous && (labels.size() != rows.size() || labels.contains(null));
        // A shared label adds no information. For differing labels expose the original spelling, even if some are absent.
        boolean showLabel = ambiguous && labels.size() > 1;
        var positions = rows.stream().sorted(Comparator.comparingInt(Row::id))
                .map(row -> new PaperPositionsDto.Position("paper_prices:" + row.id(),
                        showLabel ? formatLabel(row) : null)).toList();
        return new PaperPositionsDto.Density(density, ambiguous, requiresReview, positions);
    }

    private static String formatLabel(Row row) {
        String label = row.historicalFormatLabel();
        return label == null || label.isBlank() ? null : label;
    }
}
