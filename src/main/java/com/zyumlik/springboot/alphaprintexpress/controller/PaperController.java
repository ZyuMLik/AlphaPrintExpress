package com.zyumlik.springboot.alphaprintexpress.controller;



import com.zyumlik.springboot.alphaprintexpress.config.PaperWritePolicy;
import com.zyumlik.springboot.alphaprintexpress.model.Paper;
import com.zyumlik.springboot.alphaprintexpress.dto.PaperSaveForm;
import com.zyumlik.springboot.alphaprintexpress.dto.PaperWriteResult;
import com.zyumlik.springboot.alphaprintexpress.service.OfficeService;
import com.zyumlik.springboot.alphaprintexpress.service.PaperService;
import com.zyumlik.springboot.alphaprintexpress.service.PaperWriteException;
import com.zyumlik.springboot.alphaprintexpress.service.PaperWriteService;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Controller;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.ui.Model;
import org.springframework.util.MultiValueMap;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.*;

import java.util.LinkedHashMap;
import java.util.List;

@Controller
public class PaperController {

    private final PaperService paperService;
    private final PaperWriteService paperWriteService;
    private final OfficeService officeService;
    private final PaperWritePolicy writePolicy;
    private final boolean v2View;
    private final int catalogueInterval;

    public PaperController(PaperService paperService, PaperWriteService paperWriteService, OfficeService officeService,
                           PaperWritePolicy writePolicy, @Value("${ape.papers.view-mode:legacy}") String viewMode,
                           @Value("${ape.papers.catalogue.interval-ms:300000}") int catalogueInterval) {
        this.paperService = paperService;
        this.paperWriteService = paperWriteService;
        this.officeService = officeService;
        this.writePolicy = writePolicy;
        this.catalogueInterval = catalogueInterval;
        this.v2View = switch (viewMode) {
            case "legacy" -> false;
            case "v2" -> true;
            default -> throw new IllegalStateException("ape.papers.view-mode must be legacy or v2");
        };
    }

    @ModelAttribute
    void paperActions(Model model) {
        model.addAttribute("legacyPaperEditEnabled", writePolicy.legacyEditEnabled());
        model.addAttribute("paperCreateDeleteEnabled", writePolicy.createOrDeleteEnabled());
    }

    @Transactional(readOnly = true)
    @GetMapping({"/papers", "/"})
    public String paperSearch(@RequestParam MultiValueMap<String, String> params, Model model) {
        return catalogue(params, null, "/papers", "papers/papers", model);
    }

    @Transactional(readOnly = true)
    @GetMapping({"/papersKrilova"})
    public String paperSearchKrilova(@RequestParam MultiValueMap<String, String> params, Model model) {
        return catalogue(params, 1, "/papersKrilova", "papers/papers-krilova", model);
    }

    @Transactional(readOnly = true)
    @GetMapping({"/papersMarksa"})
    public String paperSearchMarksa(@RequestParam MultiValueMap<String, String> params, Model model) {
        return catalogue(params, 2, "/papersMarksa", "papers/papers-marksa", model);
    }

    @Transactional(readOnly = true)
    @GetMapping("/searchPapers")
    public String searchPapers(@RequestParam MultiValueMap<String, String> params, Model model) {
        return catalogue(params, null, "/searchPapers", "papers/papers", model);
    }

    private String catalogue(MultiValueMap<String, String> params, Integer pathOffice,
                             String formPath, String legacyView, Model model) {
        boolean legacySearchDefault = formPath.equals("/searchPapers");
        var query = PaperCatalogueView.parse(params, pathOffice, legacySearchDefault);
        List<Paper> papers = query.officeId() == null ? paperService.getAllPapers()
                : officeService.getOffice(query.officeId()).getPaperList();
        var ordered = query.ordered(papers);
        var matches = query.matching(ordered);
        if (!v2View) {
            model.addAttribute("allPapers", matches);
            return legacyView;
        }

        PaperCatalogueView.populate(model, query, ordered, matches, new PaperCatalogueView.Paths(
                formPath, "/papers", "/papersKrilova", "/papersMarksa", false), legacySearchDefault);
        model.addAttribute("paperCatalogueSyncInterval", catalogueInterval);
        model.addAttribute("paperCatalogueActions", true);
        model.addAttribute("paperEditorEnabled", writePolicy.protectedEnabled());
        model.addAttribute("paperProtectedDeleteEnabled", writePolicy.protectedEnabled());
        if (writePolicy.createOrDeleteEnabled()) {
            model.addAttribute("paperEditorOffices", officeService.getAllOffice());
        }
        return "papers/v2/index";
    }

    @GetMapping("/addNewPaper")
    @PreAuthorize("hasAuthority('ROLE_ADMIN')")
    public String addNewPaper(Model model){
        return paperForm(PaperSaveForm.defaults(1), model);
    }

    @GetMapping("/addNewPaperMarksa")
    @PreAuthorize("hasAuthority('ROLE_ADMIN')")
    public String addNewPaperMarksa(Model model){
        return paperForm(PaperSaveForm.defaults(2), model);
    }

    @PostMapping(value = "/savePaper", params = "!catalogueAction")
    @PreAuthorize("hasAuthority('ROLE_ADMIN')")
    public String savePaper(@Valid @ModelAttribute("paper") PaperSaveForm paper,
                            BindingResult bindingResult, Model model) {
        if (!paper.editing()) {
            requireInitialSheets(paper, bindingResult);
        }
        if (bindingResult.hasErrors()) {
            return paperForm(paper, model);
        }

        try {
            if (paper.editing()) {
                paperWriteService.update(paper.id(), paper.fields(), paper.addSheets());
            } else {
                paperWriteService.create(paper.fields(), paper.sheets(), paper.addSheets());
            }
        } catch (PaperWriteException error) {
            if (error.reason() == PaperWriteException.Reason.NOT_FOUND) {
                throw error;
            }
            String field = error.reason() == PaperWriteException.Reason.UNKNOWN_OFFICE ? "officeid" : "addSheets";
            bindingResult.rejectValue(field, error.reason().name(), error.getMessage());
            return paperForm(paper, model);
        }

        return switch (paper.officeid()) {
            case 1 -> "redirect:/papersKrilova";
            case 2 -> "redirect:/papersMarksa";
            default -> "redirect:/";
        };
    }

    @PostMapping(value = "/savePaper", params = "catalogueAction=create",
            consumes = MediaType.APPLICATION_FORM_URLENCODED_VALUE)
    @ResponseBody
    @PreAuthorize("hasAuthority('ROLE_ADMIN')")
    public ResponseEntity<?> createPaperFromCatalogue(@Valid @ModelAttribute("paper") PaperSaveForm paper,
                                                     BindingResult bindingResult) {
        writePolicy.requireCreateOrDelete();
        requireInitialSheets(paper, bindingResult);
        if (paper.editing()) {
            bindingResult.rejectValue("id", "createOnly", "Эта форма предназначена для добавления бумаги");
        }
        if (paper.addSheets() != null && paper.addSheets() != 0) {
            bindingResult.rejectValue("addSheets", "initialStockOnly", "Укажите только начальный остаток");
        }
        if (bindingResult.hasErrors()) {
            var fields = new LinkedHashMap<String, String>();
            bindingResult.getFieldErrors().forEach(error -> fields.putIfAbsent(error.getField(), error.getDefaultMessage()));
            var problem = ProblemDetail.forStatusAndDetail(HttpStatus.UNPROCESSABLE_ENTITY, "Проверьте поля бумаги.");
            problem.setProperty("code", "INVALID_PAPER_CREATION");
            problem.setProperty("fields", fields);
            return ResponseEntity.unprocessableEntity().contentType(MediaType.APPLICATION_PROBLEM_JSON).body(problem);
        }

        PaperWriteResult created = paperWriteService.create(paper.fields(), paper.sheets(), 0);
        return ResponseEntity.status(HttpStatus.CREATED).contentType(MediaType.APPLICATION_JSON).body(created);
    }

    private static void requireInitialSheets(PaperSaveForm paper, BindingResult bindingResult) {
        if (paper.sheets() == null && !bindingResult.hasFieldErrors("sheets")) {
            bindingResult.rejectValue("sheets", "required", "Укажите начальный остаток");
        }
    }

    private static String paperForm(PaperSaveForm paper, Model model) {
        model.addAttribute("paper", paper);
        model.addAttribute("title", paper.editing() ? "Редактирование бумаги" : "Добавление бумаги");
        return Integer.valueOf(2).equals(paper.officeid()) ? "papers/paper-add-marksa" : "papers/paper-add";
    }

    @GetMapping("/updatePaper")
    @PreAuthorize("hasAuthority('ROLE_SUPER_ADMIN')")
    public String updatePaper(@RequestParam("paperID") int id, Model model) {
        Paper paper = paperService.getPaper(id);
        model.addAttribute("paper", paper);
        model.addAttribute("title", "Удаление бумаги");
        return "papers/paper-editing";
    }

    @PostMapping(value = "/deletePaper", params = "!catalogueAction")
    @PreAuthorize("hasAuthority('ROLE_SUPER_ADMIN')")
    public String deletePaper(@RequestParam("paperID") int id) {
        paperWriteService.delete(id);
        return "redirect:/";
    }

    @PostMapping(value = "/deletePaper", params = "catalogueAction=delete",
            consumes = MediaType.APPLICATION_FORM_URLENCODED_VALUE)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @ResponseBody
    @PreAuthorize("hasAuthority('ROLE_SUPER_ADMIN')")
    public void deletePaperFromCatalogue(@RequestParam("paperID") int id) {
        paperWriteService.delete(id);
    }
}
