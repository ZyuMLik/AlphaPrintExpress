package com.zyumlik.springboot.alphaprintexpress.controller;

import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.RequestMapping;

@Controller
public class Gaming {

    @RequestMapping("/clicker")
    public String clicker(){
        return "gaming/clicker";
    }

}
