package com.zyumlik.springboot.alphaprintexpress.controller;



import com.zyumlik.springboot.alphaprintexpress.model.Office;
import com.zyumlik.springboot.alphaprintexpress.model.Paper;
import com.zyumlik.springboot.alphaprintexpress.model.PaperLogs;
import com.zyumlik.springboot.alphaprintexpress.service.OfficeService;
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
    @Autowired
    private OfficeService officeService;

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
        Paper paper = new Paper();
        paper.setWidth(324);
        paper.setHeight(487);
        paper.setDensity(300);
        paper.setSheets(1);

        model.addAttribute("paper", paper);
        model.addAttribute("title", "Добавление бумаги");
        return "papers/paper-add";
    }

    @GetMapping("/addNewPaperMarksa")
    @PreAuthorize("hasAuthority('ROLE_ADMIN')")
    public String addNewPaperMarksa(Model model){
        Paper paper = new Paper();
        paper.setWidth(324);
        paper.setHeight(487);
        paper.setDensity(300);
        paper.setSheets(1);

        model.addAttribute("paper", paper);
        model.addAttribute("title", "Добавление бумаги");
        return "papers/paper-add-marksa";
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
                            @RequestParam int officeid,
                            @Valid @ModelAttribute("paper") Paper paper,
                            BindingResult bindingResult) {

        Office office = officeService.getOffice(officeid);

        if (bindingResult.hasErrors()) {
            model.addAttribute("title", title);
            return "papers/paper-add";
        }

        PaperLogs paperLogs;
        if (paper.getId() == 0)  paperLogs = paperLogsService.formationOfPaperLog(null, paper);
        else  paperLogs = paperLogsService.formationOfPaperLog(paperService.getPaper(paper.getId()), paper);
        office.addPaperLogsToOffice(paperLogs);


        paper.setDateOfChanges(new Date());
        paper.setSheets(paper.getSheets() + addSheets);
        office.addPaperToOffice(paper);
        officeService.saveOffice(office);

        //удаляем строчку если логов больше 100
        List<PaperLogs> paperLogsList = paperLogsService.getAllPaperLogs();
        if (paperLogsList.size() > 100) paperLogsService.deletePaperLog(paperLogsList.get(0).getId());
        if (office.getId() == 1) return "redirect:/papersKrilova";
        if (office.getId() == 2) return "redirect:/papersMarksa";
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
//        paperLogsService.savePaperLog(paperService.getPaper(id), null);
        PaperLogs paperLogs = paperLogsService.formationOfPaperLog(paperService.getPaper(id), null);
        Office office = paperService.getPaper(id).getOfficePaper();
        office.addPaperLogsToOffice(paperLogs);
        officeService.saveOffice(office);
        //удаляем строчку если логов больше 100
        List<PaperLogs> paperLogsList = paperLogsService.getAllPaperLogs();
        if (paperLogsList.size() > 100) paperLogsService.deletePaperLog(paperLogsList.get(0).getId());

        paperService.deletePaper(id);
        return "redirect:/";
    }


}
