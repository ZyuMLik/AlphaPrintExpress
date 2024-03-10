package com.zyumlik.springboot.alphaprintexpress.controller;



import com.zyumlik.springboot.alphaprintexpress.model.Paper;
import com.zyumlik.springboot.alphaprintexpress.service.PaperService;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Controller;

import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.*;

import java.util.Comparator;
import java.util.Date;
import java.util.List;

@Controller
//@RequestMapping("/test")
public class PaperController {

    @Autowired
    private PaperService paperService;


    private final Comparator<Paper> paperComparator = Comparator.comparing(Paper::getCell).reversed();

    @GetMapping({"/papers", "/"})
    public String paperSearch(Model model){
//        List<Paper> papers = paperService.getAllPapers().stream().sorted(Comparator.comparing(Paper::getDateOfChanges).reversed()).toList();
        List<Paper> papers = paperService.getAllPapers().stream().sorted(paperComparator).toList();
//        List<Paper> papers = paperService.getAllPapers();
        model.addAttribute("allPapers", papers);
//        String name = "";
//        model.addAttribute("nameSearch", new Paper());

//        model.addAttribute("nameLogin", SecurityContextHolder.getContext().getAuthentication().getName());


        return "papers/papers";
    }
    @GetMapping("/addNewPaper")
    @PreAuthorize("hasAuthority('ROLE_ADMIN')")
    public String addNewPaper(Model model){
        Paper paper = new Paper();
        paper.setWidth(324);
        paper.setHeight(487);
        paper.setDensity(300);
        paper.setSheets(1);
        model.addAttribute("paper", paper);
        model.addAttribute("title", "Дабавление бумаги");
        return "papers/paper-editing";
    }

    @RequestMapping("/searchPapers")
    public String searchPapers(@RequestParam String name, Model model) {

        List<Paper> searchPapers = paperService.getAllPapers().stream()
                .filter(n -> n.getName().toLowerCase().contains(name.strip().toLowerCase()))
                .sorted(paperComparator)
                .toList();

        model.addAttribute("allPapers", searchPapers);
//        if (searchPapers.isEmpty()) searchPapers = paperService.getAllPapers().stream().sorted(paperComparator).toList();
//        model.addAttribute("nameSearch", new Paper());
        return "papers/papers";
    }
    @RequestMapping("/savePaper")
    @PreAuthorize("hasAuthority('ROLE_ADMIN')")
    public String savePaper(@Valid @ModelAttribute("paper") Paper paper, BindingResult bindingResult) {
        if (bindingResult.hasErrors()) return "papers/paper-editing";
        paper.setDateOfChanges(new Date());
        paperService.savePaper(paper);
        return "redirect:/";
    }

    @RequestMapping("/updatePaper")
    @PreAuthorize("hasAuthority('ROLE_ADMIN')")
    public String updatePaper(@RequestParam("paperID") int id, Model model){
        Paper paper = paperService.getPaper(id);
        model.addAttribute("paper", paper);
        model.addAttribute("title", "Редактирование бумаги");
        return "papers/paper-editing";
    }

//    @RequestMapping("/updateSheetsOnPaper")
//    public String updateSheetsOnPaper(@RequestParam("paperID") int id, @RequestParam("sheets") int sheets, Model model){
//        sheets = paperService.getPaper(id).getSheets() + sheets;
//        if (sheets < 0 ) sheets = -1;
//        model.addAttribute("sheets", sheets);
//        return "paper-editing";
//    }

    @RequestMapping("/deletePaper")
    @PreAuthorize("hasAuthority('ROLE_ADMIN')")
    public String deletePaper(@RequestParam("paperID") int id) {
        paperService.deletePaper(id);
        return "redirect:/";
    }


}
