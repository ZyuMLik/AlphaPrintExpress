package com.zyumlik.springboot.alphaprintexpress.controller.REST;

import com.zyumlik.springboot.alphaprintexpress.model.*;
import com.zyumlik.springboot.alphaprintexpress.model.Calculator.Calculator;
import com.zyumlik.springboot.alphaprintexpress.model.Calculator.CalculatorBrochures;
import com.zyumlik.springboot.alphaprintexpress.model.Calculator.PlotterCircles;
import com.zyumlik.springboot.alphaprintexpress.service.PlotterCirclesService;
import com.zyumlik.springboot.alphaprintexpress.service.PricesService.PricesService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;

import java.util.*;


@RestController
@RequestMapping("/api")
public class CalculatorRestController {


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

    @Autowired
    private PlotterCirclesService plotterCirclesService;



    private Set<String> papersNames() {

        List<PaperPrices> paperPrices = paperPricesService.getAllPrice();
        Set<String> papersNames = new LinkedHashSet<>();
        for (PaperPrices paper : paperPrices) {
            papersNames.add(paper.getName());
        }
        return papersNames;
    }

//    @RequestMapping("/calculatorCutting")
//    public String calculatorCutting(Model model) {
//        Calculator calculator = new Calculator();
//        calculator.setWidthProduct(55);
//        calculator.setHeightProduct(85);
//        calculator.setWidthPaper(324);
//        calculator.setHeightPaper(487);
//        calculator.setCutMarksDistance(3);
//        calculator.setQuantityOfProduct(0);
//
//        model.addAttribute("calculator", calculator);
//        model.addAttribute("numberOfProducts", 0);
//
//        return "calculator/calculator-cutting";
//    }
//
//    @RequestMapping("/calculatorCuttingResult")
//    public String calculatorCuttingResult(@ModelAttribute Calculator calculator,
//                                    Model model) {
//
//
//
//        model.addAttribute("calculator", calculator);
//        model.addAttribute("cuttingResult", calculator.cutting());
//        model.addAttribute("quantityOfSheets", calculator.quantityOfSheets());
//        return "calculator/calculator-cutting";
//    }
//
//    @GetMapping({"/calculatorPrices", "/calculatorPricesResult"})
//    public String calculatorPrices(Model model) {
//        Calculator calculator = new Calculator();
//        calculator.setPriceType("general");
//        calculator.setWidthProduct(210);
//        calculator.setHeightProduct(297);
//        calculator.setWidthPaper(324);
//        calculator.setHeightPaper(487);
//        calculator.setDensity(300);
//        calculator.setCutMarksDistance(3);
//        calculator.setMultiplicationFactorForLongSheets(2);
//
//
//        calculator.setQuantityOfProduct(2);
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

    @PostMapping("/calculatorPricesResult")
    public Map<String, String> calculatorPricesResult(@RequestBody Calculator calculator) {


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
        price = pricePerProduct * calculator.getQuantityOfProduct();

        Map<String, String> calculatorPricesResult = new HashMap<>();
        calculatorPricesResult.put("price", String.format(new Locale("ru", "RU"), "%,.2f", price));
        calculatorPricesResult.put("pricePerProduct",String.format(new Locale("ru", "RU"), "%,.2f", pricePerProduct));
        calculatorPricesResult.put("cuttingResult", String.valueOf(calculator.cutting()));
        calculatorPricesResult.put("quantityOfSheets", String.valueOf(calculator.quantityOfSheets()));
        calculatorPricesResult.put("density", String.valueOf(calculator.getDensity()));
        calculatorPricesResult.put("microns", String.valueOf(calculator.getMicrons()));

        return calculatorPricesResult;
    }

//    @PostMapping("/calculatorPricesResultBrochures")
//    public String calculatorPricesResultBrochures(@ModelAttribute CalculatorBrochures calculatorBrochures,
//                                         Model model) {
//        double price = calculatorBrochures.price(
//                printingPricesService.getAllPrice(),
//                paperPricesService.getAllPrice(),
//                laminationPricesService.getAllPrice(),
//                postPrintingProcessingPricesService.getAllPrice()
//        );
//        double pricePerProduct;
//        if (calculatorBrochures.getQuantityOfProduct() != 0)  pricePerProduct = (double) price / calculatorBrochures.getQuantityOfProduct();
//        else pricePerProduct = 0;
//
//        model.addAttribute("price", String.format(new Locale("ru", "RU"), "%.2f", price));
//        model.addAttribute("pricePerProduct", String.format("%.2f", pricePerProduct));
//        model.addAttribute("calculatorBrochures", calculatorBrochures);
//        model.addAttribute("papersNamesDensity", papersNames());
//        return "calculator/calculator-prices-brochures";
//    }

    @GetMapping("/plotterCircles")
    public List<PlotterCircles> getAllPlotterCircles() {
        return plotterCirclesService.getAllPlotterCircles();
    }

    @PostMapping("/plotterCirclesDiameter")
    public Map<String, PlotterCircles> getPlotterCirclesDiameter(@RequestBody int diameter) {
        Map<String, PlotterCircles> plotterCirclesResultMap = new HashMap<>();
        PlotterCircles plotterCirclesBefore = null;
        PlotterCircles plotterCircles = null;
        PlotterCircles plotterCirclesAfter = null;
        List<PlotterCircles> plotterCirclesList = plotterCirclesService.getAllPlotterCircles()
                .stream().sorted(Comparator.comparing(PlotterCircles::getDiameter)).toList();
        for(PlotterCircles plotterCirclesEl : plotterCirclesList) {
            if (plotterCirclesEl.getDiameter() < diameter) plotterCirclesBefore = plotterCirclesEl;
            else if (plotterCirclesEl.getDiameter() > diameter) {
                plotterCirclesAfter = plotterCirclesEl;
                break;
            }
            else plotterCircles = plotterCirclesEl;

        }
        plotterCirclesResultMap.put("before", plotterCirclesBefore);
        plotterCirclesResultMap.put("result", plotterCircles);
        plotterCirclesResultMap.put("after", plotterCirclesAfter);

        return plotterCirclesResultMap;
    }

    @GetMapping("/plotterCircles/{id}")
    public PlotterCircles getPlotterCircles(@PathVariable int id) {
        return plotterCirclesService.getPlotterCircles(id);
    }

    @PutMapping("/plotterCircles")
    @PreAuthorize("hasAuthority('ROLE_ADMIN')")
    public PlotterCircles savePlotterCircles(@RequestBody PlotterCircles plotterCirclesNew) {
        PlotterCircles plotterCircles = new PlotterCircles();
        plotterCircles.setSelfAdhesivePaper320x450ToSubstrate(-1);
        plotterCircles.setSelfAdhesivePaper324x470ToSubstrate(-1);
        plotterCircles.setSelfAdhesivePaper324x487ToSubstrate(-1);
        plotterCircles.setSelfAdhesiveUPM320x450ToSubstrate(-1);
        plotterCircles.setPaper320x450(-1);
        plotterCircles.setPaper324x470(-1);
        plotterCircles.setPaper324x487(-1);
        if (plotterCirclesNew.getId() == 0) {
            List<PlotterCircles> plotterCirclesList = plotterCirclesService.getAllPlotterCircles()
                    .stream().filter(x -> x.getDiameter() == plotterCirclesNew.getDiameter()).toList();
            if (!plotterCirclesList.isEmpty()) {
                plotterCircles = plotterCirclesList.get(0);
            }
            plotterCircles.setDiameter(plotterCirclesNew.getDiameter());
        } else {
            plotterCircles = plotterCirclesService.getPlotterCircles(plotterCirclesNew.getId());
        }
        if (plotterCirclesNew.getSelfAdhesivePaper320x450ToSubstrate() > -1)
            plotterCircles.setSelfAdhesivePaper320x450ToSubstrate(plotterCirclesNew.getSelfAdhesivePaper320x450ToSubstrate());
        if (plotterCirclesNew.getSelfAdhesivePaper324x470ToSubstrate() > -1)
            plotterCircles.setSelfAdhesivePaper324x470ToSubstrate(plotterCirclesNew.getSelfAdhesivePaper324x470ToSubstrate());
        if (plotterCirclesNew.getSelfAdhesivePaper324x487ToSubstrate() > -1)
            plotterCircles.setSelfAdhesivePaper324x487ToSubstrate(plotterCirclesNew.getSelfAdhesivePaper324x487ToSubstrate());
        if (plotterCirclesNew.getSelfAdhesiveUPM320x450ToSubstrate() > -1)
            plotterCircles.setSelfAdhesiveUPM320x450ToSubstrate(plotterCirclesNew.getSelfAdhesiveUPM320x450ToSubstrate());
        if (plotterCirclesNew.getPaper320x450() > -1)
            plotterCircles.setPaper320x450(plotterCirclesNew.getPaper320x450());
        if (plotterCirclesNew.getPaper324x470() > -1)
            plotterCircles.setPaper324x470(plotterCirclesNew.getPaper324x470());
        if (plotterCirclesNew.getPaper324x487() > -1)
            plotterCircles.setPaper324x487(plotterCirclesNew.getPaper324x487());

        plotterCirclesService.savePlotterCircles(plotterCircles);

        return plotterCircles;
    }
}
