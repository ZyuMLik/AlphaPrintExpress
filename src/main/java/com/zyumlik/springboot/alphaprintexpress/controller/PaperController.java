package com.zyumlik.springboot.alphaprintexpress.controller;

import com.zyumlik.springboot.alphaprintexpress.service.PaperService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;

@Controller
public class PaperController {

    @Autowired
    private PaperService paperService;

    @GetMapping("/")
    public String home(){
        return "home";
    }

    @GetMapping("/paperSearch")
    public String paperSearch(Model model){
        model.addAttribute("search", "Ищем бумагу");
        paperService.getAllPapers();

        return "paper-search";
    }



}
