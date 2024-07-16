package com.zyumlik.springboot.alphaprintexpress.controller.REST;


import com.zyumlik.springboot.alphaprintexpress.model.Paper;
import com.zyumlik.springboot.alphaprintexpress.service.PaperService;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.*;

import java.util.*;

@RestController
@RequestMapping("/api")
public class PaperRestController {

    @Autowired
    private PaperService paperService;

    @GetMapping("/papers")
    public List<Paper> getAllPapers() {
        return paperService.getAllPapers();
    }

    @GetMapping("/papers/{id}")
    public Paper getPaper(@PathVariable int id) {
        return paperService.getPaper(id);
    }

    @PutMapping("/papers")
    @PreAuthorize("hasAuthority('ROLE_ADMIN')")
    public Paper savePaper(@RequestBody Paper paperUpdate) {

        Paper oldPaper = paperService.getPaper(paperUpdate.getId());

        oldPaper.setCell(paperUpdate.getCell());
        oldPaper.setName(paperUpdate.getName());
        oldPaper.setDensity(paperUpdate.getDensity());
        oldPaper.setWidth(paperUpdate.getWidth());
        oldPaper.setHeight(paperUpdate.getHeight());
        oldPaper.setSheets(oldPaper.getSheets() + paperUpdate.getSheets());
        oldPaper.setDateOfChanges(new Date());

        paperService.savePaper(oldPaper);

        return oldPaper;
    }


//    @GetMapping("/papers/{id}")
//    public ResponseEntity<Paper> getPaper(@PathVariable int id){
//        System.out.println(paperService.getPaper(id));
//        Paper paper =  paperService.getPaper(id);
//        return new ResponseEntity<>(paper, HttpStatus.OK);
//    }

//    new ResponseEntity<>(someObject, HttpStatus.OK)

//    @GetMapping("/addNewPaper")
//    @PreAuthorize("hasAuthority('ROLE_ADMIN')")
//    public String addNewPaper(Model model){
//        Paper paper = new Paper();
//        paper.setWidth(324);
//        paper.setHeight(487);
//        paper.setDensity(300);
//        paper.setSheets(1);
//        model.addAttribute("paper", paper);
//        model.addAttribute("title", "Добавление бумаги");
//        return "papers/paper-editing";
//    }
//
//    @RequestMapping("/savePaper")
//    @PreAuthorize("hasAuthority('ROLE_ADMIN')")
//    public String savePaper(@RequestParam("addSheets") int addSheets,
//                            Model model,
//                            @RequestParam String title,
//                            @Valid @ModelAttribute("paper") Paper paper,
//                            BindingResult bindingResult) {
//
//        if (bindingResult.hasErrors()) {
//            model.addAttribute("title", title);
//            return "papers/paper-editing";
//        }
//        paper.setDateOfChanges(new Date());
//        paper.setSheets(paper.getSheets() + addSheets);
//        paperService.savePaper(paper);
//
//        // Переписать когда разделю создание бумаги и редакирование бумаги!!!!
////        Paper paperSQL = paperService.getPaper(paperEdit.getId());
////        paperSQL.setDateOfChanges(new Date());
////        paperSQL.setSheets(paperSQL.getSheets() + addSheets);
////
////        paperService.savePaper(paperSQL);
//
//        return "redirect:/";
//    }
//
//    @RequestMapping("/updatePaper")
//    @PreAuthorize("hasAuthority('ROLE_ADMIN')")
//    public String updatePaper(@RequestParam("paperID") int id, Model model){
//        Paper paper = paperService.getPaper(id);
//        model.addAttribute("paper", paper);
//        model.addAttribute("title", "Редактирование бумаги");
//        return "papers/paper-editing";
//    }
//
//    @RequestMapping("/deletePaper")
//    @PreAuthorize("hasAuthority('ROLE_SUPER_ADMIN')")
//    public String deletePaper(@RequestParam("paperID") int id) {
//        paperService.deletePaper(id);
//        return "redirect:/";
//    }


}
