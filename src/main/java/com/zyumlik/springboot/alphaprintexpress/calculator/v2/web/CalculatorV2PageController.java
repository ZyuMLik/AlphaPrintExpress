package com.zyumlik.springboot.alphaprintexpress.calculator.v2.web;

import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;

@Controller
public class CalculatorV2PageController {
    public static final String PATH = "/calculator/v2";

    @GetMapping(PATH)
    public String page(HttpServletResponse response) {
        response.setHeader(HttpHeaders.CACHE_CONTROL, CacheControl.noStore().getHeaderValue());
        return "calculator/calculator-v2";
    }
}
