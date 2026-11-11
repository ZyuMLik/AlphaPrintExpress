package com.zyumlik.springboot.alphaprintexpress;

import com.zyumlik.springboot.alphaprintexpress.model.Paper;
import com.zyumlik.springboot.alphaprintexpress.service.OfficeService;
import com.zyumlik.springboot.alphaprintexpress.service.PaperService;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Controller;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.util.UriComponentsBuilder;

@Controller
@TestComponent
public class PapersV2LabController {
    private static final String PREVIEW = "/lab/papers-v2";
    private static final Pattern NAME_SEPARATOR = Pattern.compile("[\\s|-]+", Pattern.UNICODE_CHARACTER_CLASS);
    private static final Pattern NUMBER = Pattern.compile("[0-9]+");
    private static final List<Comparator<Paper>> SORT_ORDERS = List.of(
            Comparator.comparing(Paper::getDateOfChanges, Comparator.nullsLast(Comparator.reverseOrder())),
            Comparator.comparing(Paper::getName),
            Comparator.comparing(Paper::getCell),
            Comparator.comparingInt(Paper::getSheets),
            Comparator.comparingInt(Paper::getDensity));

    private final PaperService paperService;
    private final OfficeService officeService;

    PapersV2LabController(PaperService paperService, OfficeService officeService) {
        this.paperService = paperService;
        this.officeService = officeService;
    }

    @Transactional(readOnly = true)
    @GetMapping(PREVIEW)
    public String preview(@RequestParam(name = "officeId", required = false) String officeParam,
                          @RequestParam(defaultValue = "") String name,
                          @RequestParam(defaultValue = "") String cell,
                          @RequestParam(name = "sort", required = false) String sortParam,
                          Model model) {
        Integer officeId = parseCode(officeParam, 1, 2, "officeId");
        Integer sort = parseCode(sortParam, 0, SORT_ORDERS.size() - 1, "sort");
        int sortOrder = sort == null ? 0 : sort;

        List<Paper> papers = officeId == null
                ? paperService.getAllPapers()
                : officeService.getOffice(officeId).getPaperList();
        List<Paper> catalogue = papers.stream().sorted(SORT_ORDERS.get(sortOrder)).toList();
        List<String> nameTokens = Arrays.stream(NAME_SEPARATOR.split(normalize(name)))
                .filter(token -> !token.isEmpty()).toList();
        List<String> textTokens = nameTokens.stream().filter(token -> !NUMBER.matcher(token).matches()).toList();
        List<String> densityTokens = nameTokens.stream().filter(token -> NUMBER.matcher(token).matches())
                .map(token -> token.replaceFirst("^0+(?!$)", "")).toList();
        String cellQuery = normalize(cell.strip());
        List<Paper> matches = catalogue.stream()
                .filter(paper -> matchesName(paper, textTokens))
                .filter(paper -> densityTokens.stream().allMatch(Integer.toString(paper.getDensity())::equals))
                .filter(paper -> cellQuery.isEmpty() || normalize(paper.getCell()).contains(cellQuery))
                .toList();
        model.addAttribute("allPapers", matches);
        model.addAttribute("catalogue", catalogue);
        model.addAttribute("matchingPaperIds", matches.stream().map(Paper::getId).collect(Collectors.toSet()));
        model.addAttribute("activeOfficeId", officeId);
        model.addAttribute("name", name);
        model.addAttribute("cell", cell);
        model.addAttribute("sort", sort);
        model.addAttribute("krilovaLink", officeLink(1, name, cell, sort));
        model.addAttribute("marksaLink", officeLink(2, name, cell, sort));
        model.addAttribute("allPapersLink", officeLink(null, name, cell, sort));
        model.addAttribute("labPreview", true);
        return "papers/v2/index";
    }

    private static Integer parseCode(String value, int min, int max, String parameter) {
        if (value == null) {
            return null;
        }
        int code;
        try {
            code = Integer.parseInt(value.strip());
        } catch (NumberFormatException invalidNumber) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid " + parameter);
        }
        if (code < min || code > max) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unknown " + parameter);
        }
        return code;
    }

    private static boolean matchesName(Paper paper, List<String> tokens) {
        if (tokens.isEmpty()) {
            return true;
        }
        String paperName = normalize(paper.getName());
        return tokens.stream().allMatch(paperName::contains);
    }

    private static String normalize(String value) {
        return value.toLowerCase(Locale.ROOT).replace('ё', 'е');
    }

    private static String officeLink(Integer officeId, String name, String cell, Integer sort) {
        var link = UriComponentsBuilder.fromPath(PREVIEW);
        if (officeId != null) {
            link.queryParam("officeId", officeId);
        }
        if (!name.isEmpty()) {
            link.queryParam("name", "{name}");
        }
        if (!cell.isEmpty()) {
            link.queryParam("cell", "{cell}");
        }
        if (sort != null) {
            link.queryParam("sort", sort);
        }
        return link.encode().buildAndExpand(Map.of("name", name, "cell", cell)).toUriString();
    }
}
