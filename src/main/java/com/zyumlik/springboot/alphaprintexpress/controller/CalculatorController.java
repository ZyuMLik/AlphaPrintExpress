package com.zyumlik.springboot.alphaprintexpress.controller;

import com.zyumlik.springboot.alphaprintexpress.model.Calculator.Calculator;
import com.zyumlik.springboot.alphaprintexpress.model.PaperPrices;
import com.zyumlik.springboot.alphaprintexpress.model.PostPrintingProcessing;
import com.zyumlik.springboot.alphaprintexpress.model.PriceOfLamination;
import com.zyumlik.springboot.alphaprintexpress.model.PriceOfPrinting;
import com.zyumlik.springboot.alphaprintexpress.service.PricesService.PricesService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;

import java.util.*;
import java.util.stream.Collectors;


@Controller
public class CalculatorController {


    @Autowired
    private PricesService<PriceOfPrinting> printingPricesService;

    @Autowired
    private PricesService<PaperPrices> paperPricesService;


    @Autowired
    private PricesService<PriceOfLamination> laminationPricesService;

    @Autowired
    private PricesService<PostPrintingProcessing> postPrintingProcessingPricesService;



    private Set<String> papersNames() {

        List<PaperPrices> paperPrices = paperPricesService.getAllPrice();
        Set<String> papersNames = new LinkedHashSet<>();
        for (PaperPrices paper : paperPrices) {
            papersNames.add(paper.getName());
        }
        return papersNames;
    }

    @RequestMapping("/calculatorCutting")
    public String calculatorCutting(Model model) {
        Calculator calculator = new Calculator();
        calculator.setWidthProduct(55);
        calculator.setHeightProduct(85);
        calculator.setWidthPaper(324);
        calculator.setHeightPaper(487);
        calculator.setCutMarksDistance(3);
        calculator.setQuantityOfProduct(0);

        model.addAttribute("calculator", calculator);
        model.addAttribute("numberOfProducts", 0);

        return "calculator/calculator-cutting";
    }

    @RequestMapping("/calculatorCuttingResult")
    public String calculatorCuttingResult(@ModelAttribute Calculator calculator,
                                    Model model) {



        model.addAttribute("calculator", calculator);
        model.addAttribute("cuttingResult", calculator.cutting());
        model.addAttribute("quantityOfSheets", calculator.quantityOfSheets());
        return "calculator/calculator-cutting";
    }

    @GetMapping({"/calculatorPrices", "/calculatorPricesResult"})
    public String calculatorPrices(Model model) {
        Calculator calculator = new Calculator();
        calculator.setPriceType("general");
        calculator.setWidthProduct(55);
        calculator.setHeightProduct(85);
        calculator.setWidthPaper(324);
        calculator.setHeightPaper(487);
        calculator.setDensity(300);
        calculator.setCutMarksDistance(3);


        calculator.setQuantityOfProduct(0);

        calculator.setBendingQuantity(0);
        calculator.setFoldingQuantity(0);
        calculator.setPerforationQuantity(0);
        calculator.setDrillingQuantity(0);

        calculator.setPostPrintingProcessing(List.of("Резка"));

        calculator.setChroma("4+0");
        calculator.setNamePaper("Titan, мел. SILK, GLOSS");
        calculator.setNameLamination("Без ламинации");
        calculator.setMicrons(32);


        model.addAttribute("calculator", calculator);
        model.addAttribute("papersNamesDensity", papersNames());
        return "calculator/calculator-prices";
    }

    @PostMapping("/calculatorPricesResult")
    public String calculatorPricesResult(@ModelAttribute Calculator calculator,
                                          Model model) {
        int price = calculator.price(
                printingPricesService.getAllPrice(),
                paperPricesService.getAllPrice(),
                laminationPricesService.getAllPrice(),
                postPrintingProcessingPricesService.getAllPrice()
        );
        double pricePerProduct;
        if (calculator.getQuantityOfProduct() != 0)  pricePerProduct = (double) price / calculator.getQuantityOfProduct();
        else pricePerProduct = 0;

        model.addAttribute("price", price);
        model.addAttribute("pricePerProduct", String.format("%.2f", pricePerProduct));
        model.addAttribute("calculator", calculator);
        model.addAttribute("papersNamesDensity", papersNames());
        model.addAttribute("cuttingResult", calculator.cutting());
        model.addAttribute("quantityOfSheets", calculator.quantityOfSheets());
        return "calculator/calculator-prices";
    }

//    @GetMapping("/calculatorPricesResult")
//    public String calculatorPricesResultNull(Model model) {
//        Calculator calculator = new Calculator();
//        calculator.setWidthProduct(55);
//        calculator.setHeightProduct(85);
//        calculator.setWidthPaper(324);
//        calculator.setHeightPaper(487);
//        calculator.setDensity(300);
//        calculator.setCutMarksDistance(3);
//
//
//        calculator.setQuantityOfProduct(0);
//
//        calculator.setBendingQuantity(0);
//        calculator.setFoldingQuantity(0);
//        calculator.setPerforationQuantity(0);
//        calculator.setDrillingQuantity(0);
//
//        calculator.setPostPrintingProcessing(List.of("Резка"));
//
//        calculator.setChroma("4+0");
//        calculator.setNamePaper("Titan, мел. SILK, GLOSS");
//        calculator.setNameLamination("Без ламинации");
//        calculator.setMicrons(32);
//
//
//        model.addAttribute("calculator", calculator);
//        model.addAttribute("papersNamesDensity", papersNames());
//        return "calculator/calculator-prices";
//    }

}
