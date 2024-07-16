package com.zyumlik.springboot.alphaprintexpress.controller;

import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.RequestMapping;

@Controller
public class AboutCompany {

    @RequestMapping("/aboutCompany")
    public String aboutCompany() {
        return "about-company";
    }
}
