package com.zyumlik.springboot.alphaprintexpress.controller;



import com.zyumlik.springboot.alphaprintexpress.model.Office;
import com.zyumlik.springboot.alphaprintexpress.model.Paper;
import com.zyumlik.springboot.alphaprintexpress.dto.PaperSaveForm;
import com.zyumlik.springboot.alphaprintexpress.service.OfficeService;
import com.zyumlik.springboot.alphaprintexpress.service.PaperService;
import com.zyumlik.springboot.alphaprintexpress.service.PaperWriteException;
import com.zyumlik.springboot.alphaprintexpress.service.PaperWriteService;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.*;

import java.util.*;

@Controller
//@RequestMapping("/test")
public class PaperController {

    private final PaperService paperService;
    private final PaperWriteService paperWriteService;
    private final OfficeService officeService;

    public PaperController(PaperService paperService, PaperWriteService paperWriteService, OfficeService officeService) {
        this.paperService = paperService;
        this.paperWriteService = paperWriteService;
        this.officeService = officeService;
    }

    private final List<Comparator<Paper>> comparatorList =
            new ArrayList<>(List.of(
                    Comparator.comparing(Paper::getDateOfChanges).reversed(),
                    Comparator.comparing(Paper::getName),
                    Comparator.comparing(Paper::getCell),
                    Comparator.comparing(Paper::getSheets),
                    Comparator.comparing(Paper::getDensity)
            ));

    @GetMapping({"/papers", "/"})
    public String paperSearch(Model model){
        List<Paper> papers = paperService.getAllPapers().stream().sorted(comparatorList.get(0)).toList();
        model.addAttribute("allPapers", papers);
        return "papers/papers";
    }

    @GetMapping({"/papersKrilova"})
    public String paperSearchKrilova(Model model){
        Office officeKriliva = officeService.getOffice(1);
        List<Paper> papers = officeKriliva.getPaperList().stream().sorted(comparatorList.get(0)).toList();
        model.addAttribute("allPapers", papers);
        return "papers/papers-krilova";
    }

    @GetMapping({"/papersMarksa"})
    public String paperSearchMarksa(Model model){
        Office officeKriliva = officeService.getOffice(2);
        List<Paper> papers = officeKriliva.getPaperList().stream().sorted(comparatorList.get(0)).toList();
        model.addAttribute("allPapers", papers);
        return "papers/papers-marksa";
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

    @RequestMapping("/searchPapers")
    public String searchPapers(@RequestParam String name,
                               @RequestParam int sort,
                               Model model) {

        String[] names = name.strip().toLowerCase().replace("ё", "е").split("[ |-]");

        List<Paper> searchPapers = paperService.getAllPapers().stream()
                .filter(paper ->
                        Arrays.stream(names).allMatch(n ->
                                paper.getName().toLowerCase().replace("ё", "е").contains(n))
                )
                .sorted(comparatorList.get(sort))
                .toList();

        model.addAttribute("allPapers", searchPapers);
        return "papers/papers";
    }
    @PostMapping("/savePaper")
    @PreAuthorize("hasAuthority('ROLE_ADMIN')")
    public String savePaper(@Valid @ModelAttribute("paper") PaperSaveForm paper,
                            BindingResult bindingResult, Model model) {
        if (!paper.editing() && paper.sheets() == null && !bindingResult.hasFieldErrors("sheets")) {
            bindingResult.rejectValue("sheets", "required", "Укажите начальный остаток");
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

    @PostMapping("/deletePaper")
    @PreAuthorize("hasAuthority('ROLE_SUPER_ADMIN')")
    public String deletePaper(@RequestParam("paperID") int id) {
        paperWriteService.delete(id);
        return "redirect:/";
    }
}
