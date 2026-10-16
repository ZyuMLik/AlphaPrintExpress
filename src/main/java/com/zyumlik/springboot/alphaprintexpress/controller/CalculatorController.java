package com.zyumlik.springboot.alphaprintexpress.controller;

import com.zyumlik.springboot.alphaprintexpress.model.*;
import com.zyumlik.springboot.alphaprintexpress.model.Calculator.Calculator;
import com.zyumlik.springboot.alphaprintexpress.model.Calculator.CalculatorBrochures;
import com.zyumlik.springboot.alphaprintexpress.model.Calculator.PlotterCircles;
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
    private PricesService<PriceOfLaminationAgency> laminationAgencyPricesService;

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
        calculator.setWidthProduct(210);
        calculator.setHeightProduct(297);
        calculator.setWidthPaper(324);
        calculator.setHeightPaper(487);
        calculator.setDensity(300);
        calculator.setCutMarksDistance(3);
        calculator.setMultiplicationFactorForLongSheets(2);


        calculator.setQuantityOfProduct(2);

        calculator.setBendingQuantity(0);
        calculator.setFoldingQuantity(0);
        calculator.setPerforationQuantity(0);
        calculator.setDrillingQuantity(0);

        calculator.setPostPrintingProcessing(List.of("Резка"));

        calculator.setChroma("4+0");
        calculator.setNamePaper("Titan, мел. TITAN");
        calculator.setNameLamination("Без ламинации");
        calculator.setMicrons(32);


        model.addAttribute("calculator", calculator);
        model.addAttribute("papersNamesDensity", papersNames());
        return "calculator/calculator-prices";
    }

    @PostMapping("/calculatorPricesResult")
    public String calculatorPricesResult(@ModelAttribute Calculator calculator,
                                          Model model) {

        if (calculator.getPriceType().equals("agancy")) {

        }

        double price = calculator.price(
                printingPricesService.getAllPrice(),
                paperPricesService.getAllPrice(),
                calculator.getPriceType().equals("general") ? laminationPricesService.getAllPrice() :
                        laminationAgencyPricesService.getAllPrice().stream()
                                .map(PriceOfLaminationAgency::priceOfLaminationAgencyConvertToPriceOfLamination).toList(),
//                laminationPricesService.getAllPrice(),
//                laminationAgencyPricesService.getAllPrice(),
                postPrintingProcessingPricesService.getAllPrice()
        );
        double pricePerProduct;
        if (calculator.getQuantityOfProduct() != 0)  pricePerProduct =
                Math.round( (double) price / calculator.getQuantityOfProduct() * 10) / 10.0;
        else pricePerProduct = 0;
//        pricePerProduct = Math.round(pricePerProduct * 10) / 10.0;
        price = pricePerProduct * calculator.getQuantityOfProduct();

//        model.addAttribute("price", price);
        model.addAttribute("price", String.format(new Locale("ru", "RU"), "%.2f", price));
        model.addAttribute("pricePerProduct", String.format("%.2f", pricePerProduct));
        model.addAttribute("calculator", calculator);
        model.addAttribute("papersNamesDensity", papersNames());
        model.addAttribute("cuttingResult", calculator.cutting());
        model.addAttribute("quantityOfSheets", calculator.quantityOfSheets());
        return "calculator/calculator-prices";
    }

    @GetMapping({"/calculatorPricesBrochures", "/calculatorPricesResultBrochures"})
    public String calculatorPricesBrochures(Model model) {

        CalculatorBrochures calculatorBrochures = new CalculatorBrochures();

        calculatorBrochures.setPriceType("general");
        calculatorBrochures.setWidthProduct(210);
        calculatorBrochures.setHeightProduct(297);
        calculatorBrochures.setQuantityOfProduct(1);
        calculatorBrochures.setMethodOfAssembly("Переплет скобой");
        calculatorBrochures.setSideOfAssembly("longSide");

        calculatorBrochures.setChromaCover("4+0");
        calculatorBrochures.setWidthPaperCover(324);
        calculatorBrochures.setHeightPaperCover(487);
        calculatorBrochures.setDensityCover(300);
        calculatorBrochures.setNamePaperCover("Titan, мел. TITAN");
        calculatorBrochures.setNameLaminationCover("Без ламинации");
        calculatorBrochures.setMicronsCover(32);

        calculatorBrochures.setChromaBlock("4+4");
        calculatorBrochures.setQuantityPagesOfBlock(4);
        calculatorBrochures.setWidthPaperBlock(324);
        calculatorBrochures.setHeightPaperBlock(487);
        calculatorBrochures.setDensityBlock(300);
        calculatorBrochures.setNamePaperBlock("Titan, мел. TITAN");
        calculatorBrochures.setNameLaminationBlock("Без ламинации");
        calculatorBrochures.setMicronsBlock(32);


        model.addAttribute("calculatorBrochures", calculatorBrochures);
        model.addAttribute("papersNamesDensity", papersNames());
        return "calculator/calculator-prices-brochures";
    }

    @PostMapping("/calculatorPricesResultBrochures")
    public String calculatorPricesResultBrochures(@ModelAttribute CalculatorBrochures calculatorBrochures,
                                         Model model) {
        double price = calculatorBrochures.price(
                printingPricesService.getAllPrice(),
                paperPricesService.getAllPrice(),
                calculatorBrochures.getPriceType().equals("general") ? laminationPricesService.getAllPrice() :
                        laminationAgencyPricesService.getAllPrice().stream()
                                .map(PriceOfLaminationAgency::priceOfLaminationAgencyConvertToPriceOfLamination).toList(),
//                laminationPricesService.getAllPrice(),
//                laminationAgencyPricesService.getAllPrice(),
                postPrintingProcessingPricesService.getAllPrice()
        );
        double pricePerProduct;
        if (calculatorBrochures.getQuantityOfProduct() != 0)  pricePerProduct = (double) price / calculatorBrochures.getQuantityOfProduct();
        else pricePerProduct = 0;

        model.addAttribute("price", String.format(new Locale("ru", "RU"), "%.2f", price));
        model.addAttribute("pricePerProduct", String.format("%.2f", pricePerProduct));
        model.addAttribute("calculatorBrochures", calculatorBrochures);
        model.addAttribute("papersNamesDensity", papersNames());
        return "calculator/calculator-prices-brochures";
    }

    @GetMapping("/plotterCircles")
    public String plotterCircles() {
        return "calculator/calculator-plotter";
    }

}
