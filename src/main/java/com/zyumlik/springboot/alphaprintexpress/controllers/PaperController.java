package com.zyumlik.springboot.alphaprintexpress.controllers;

import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;

@Controller
public class PaperController {

    @GetMapping("/")
    public String home(){
        return "home";
    }

    @GetMapping("/paperSearch")
    public String paperSearch(Model model){
        model.addAttribute("search", "Ищем бумагу");
        return "paper-search";
    }



}
