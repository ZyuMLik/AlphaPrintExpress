package com.zyumlik.springboot.alphaprintexpress.controller;

import com.zyumlik.springboot.alphaprintexpress.model.Paper;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.springframework.http.HttpStatus;
import org.springframework.ui.Model;
import org.springframework.util.MultiValueMap;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.util.UriComponentsBuilder;

/** Server-side search, including the GET fallback for the live catalogue. */
public final class PaperCatalogueView {
    private static final Pattern LEGACY_SEPARATOR = Pattern.compile("[ |-]");
    private static final Pattern V2_SEPARATOR = Pattern.compile("[\\s|-]+", Pattern.UNICODE_CHARACTER_CLASS);
    private static final Pattern NUMBER = Pattern.compile("[0-9]+");
    private static final List<Comparator<Paper>> SORT_ORDERS = List.of(
            Comparator.comparing(Paper::getDateOfChanges, Comparator.nullsLast(Comparator.reverseOrder())),
            Comparator.comparing(Paper::getName),
            Comparator.comparing(Paper::getCell),
            Comparator.comparingInt(Paper::getSheets),
            Comparator.comparingInt(Paper::getDensity));

    private PaperCatalogueView() {}

    public record Paths(String form, String all, String krilova, String marksa, boolean officeInQuery) {}

    public record Query(String name, String cell, Integer sort, Integer officeId, boolean legacyName) {
        public List<Paper> ordered(List<Paper> papers) {
            return papers.stream().sorted(SORT_ORDERS.get(sort == null ? 0 : sort)).toList();
        }

        public List<Paper> matching(List<Paper> orderedPapers) {
            var separator = legacyName ? LEGACY_SEPARATOR : V2_SEPARATOR;
            var tokens = Arrays.stream(separator.split(normalize(name.strip())))
                    .filter(token -> !token.isEmpty()).toList();
            String cellQuery = normalize(cell.strip());
            if (tokens.isEmpty() && cellQuery.isEmpty()) {
                return orderedPapers;
            }
            return orderedPapers.stream().filter(paper -> {
                String paperName = normalize(paper.getName());
                String density = Integer.toString(paper.getDensity());
                return (cellQuery.isEmpty() || normalize(paper.getCell()).contains(cellQuery))
                        && tokens.stream().allMatch(token -> !legacyName && NUMBER.matcher(token).matches()
                                ? density.equals(token.replaceFirst("^0+(?!$)", ""))
                                : paperName.contains(token));
            }).toList();
        }
    }

    public static Query parse(MultiValueMap<String, String> params, Integer pathOffice, boolean legacyDefault) {
        String mode = single(params, "searchMode");
        boolean legacyName = mode == null ? legacyDefault : switch (mode) {
            case "legacy" -> true;
            case "v2" -> false;
            default -> throw badParameter("searchMode");
        };
        Integer officeId = number(single(params, "officeId"), 1, 2, "officeId");
        if (pathOffice != null && officeId != null && !pathOffice.equals(officeId)) {
            throw badParameter("officeId");
        }
        Integer sort = number(single(params, "sort"), 0, SORT_ORDERS.size() - 1, "sort");
        String name = single(params, "name");
        String cell = single(params, "cell");
        if (legacyDefault && legacyName) {
            if (name == null) throw badParameter("name");
            if (sort == null) throw badParameter("sort");
        }
        return new Query(name == null ? "" : name, cell == null ? "" : cell, sort,
                pathOffice == null ? officeId : pathOffice, legacyName);
    }

    public static void populate(Model model, Query query, List<Paper> ordered, List<Paper> matches,
                                Paths paths, boolean legacyDefault) {
        model.addAttribute("allPapers", matches);
        model.addAttribute("catalogue", ordered);
        model.addAttribute("matchingPaperIds", matches.stream().map(Paper::getId).collect(Collectors.toSet()));
        model.addAttribute("activeOfficeId", query.officeId());
        model.addAttribute("name", query.name());
        model.addAttribute("cell", query.cell());
        model.addAttribute("sort", query.sort());
        model.addAttribute("krilovaLink", link(paths.krilova(), paths.officeInQuery() ? 1 : null, query));
        model.addAttribute("marksaLink", link(paths.marksa(), paths.officeInQuery() ? 2 : null, query));
        model.addAttribute("allPapersLink", link(paths.all(), null, query));
        model.addAttribute("catalogueFormPath", paths.form());
        model.addAttribute("legacySearch", query.legacyName());
        model.addAttribute("legacySearchDefault", legacyDefault);
        model.addAttribute("liveCatalogue", true);
    }

    private static String link(String path, Integer officeId, Query query) {
        var link = UriComponentsBuilder.fromPath(path);
        if (officeId != null) link.queryParam("officeId", officeId);
        if (!query.name().isEmpty()) {
            link.queryParam("name", "{name}");
            if (query.legacyName()) link.queryParam("searchMode", "legacy");
        }
        if (!query.cell().isEmpty()) link.queryParam("cell", "{cell}");
        if (query.sort() != null) link.queryParam("sort", query.sort());
        return link.encode().buildAndExpand(Map.of("name", query.name(), "cell", query.cell())).toUriString();
    }

    private static String single(MultiValueMap<String, String> params, String key) {
        var values = params.get(key);
        if (values == null) return null;
        if (values.size() != 1) throw badParameter(key);
        return values.get(0);
    }

    private static Integer number(String value, int min, int max, String key) {
        if (value == null) return null;
        try {
            int result = Integer.parseInt(value.strip());
            if (result >= min && result <= max) return result;
        } catch (NumberFormatException ignored) {
            // Malformed and out-of-range values have the same HTTP contract.
        }
        throw badParameter(key);
    }

    private static ResponseStatusException badParameter(String key) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid " + key);
    }

    private static String normalize(String value) {
        return value.toLowerCase(Locale.ROOT).replace('ё', 'е');
    }
}
