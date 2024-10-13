package com.zyumlik.springboot.alphaprintexpress.controller;



import com.zyumlik.springboot.alphaprintexpress.model.Paper;
import com.zyumlik.springboot.alphaprintexpress.service.PaperLogsService;
import com.zyumlik.springboot.alphaprintexpress.service.PaperService;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.*;

import java.util.*;
import java.util.stream.Stream;

@Controller
//@RequestMapping("/test")
public class PaperController {

    @Autowired
    private PaperService paperService;
    @Autowired
    private PaperLogsService paperLogsService;

//    private final Comparator<Paper> paperComparator = Comparator.comparing(Paper::getDateOfChanges).reversed();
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

    @GetMapping("/addNewPaper")
    @PreAuthorize("hasAuthority('ROLE_ADMIN')")
    public String addNewPaper(Model model){
        Paper paper = new Paper();
        paper.setWidth(324);
        paper.setHeight(487);
        paper.setDensity(300);
        paper.setSheets(1);
        model.addAttribute("paper", paper);
        model.addAttribute("title", "Добавление бумаги");
        return "papers/paper-editing";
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
    @RequestMapping("/savePaper")
    @PreAuthorize("hasAuthority('ROLE_ADMIN')")
    public String savePaper(@RequestParam("addSheets") int addSheets,
                            Model model,
                            @RequestParam String title,
                            @Valid @ModelAttribute("paper") Paper paper,
                            BindingResult bindingResult) {

        if (bindingResult.hasErrors()) {
            model.addAttribute("title", title);
            return "papers/paper-editing";
        }

        if (paper.getId() == 0) paperLogsService.savePaperLog(null, paper);
        else paperLogsService.savePaperLog(paperService.getPaper(paper.getId()), paper);

        paper.setDateOfChanges(new Date());
        paper.setSheets(paper.getSheets() + addSheets);
        paperService.savePaper(paper);

        // Переписать когда разделю создание бумаги и редакирование бумаги!!!!
//        Paper paperSQL = paperService.getPaper(paperEdit.getId());
//        paperSQL.setDateOfChanges(new Date());
//        paperSQL.setSheets(paperSQL.getSheets() + addSheets);
//
//        paperService.savePaper(paperSQL);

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

    @RequestMapping("/deletePaper")
    @PreAuthorize("hasAuthority('ROLE_SUPER_ADMIN')")
    public String deletePaper(@RequestParam("paperID") int id) {
        paperLogsService.savePaperLog(paperService.getPaper(id), null);
        paperService.deletePaper(id);
        return "redirect:/";
    }


}
