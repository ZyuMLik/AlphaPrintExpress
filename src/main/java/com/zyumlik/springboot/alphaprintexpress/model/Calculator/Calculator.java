package com.zyumlik.springboot.alphaprintexpress.model.Calculator;




import com.zyumlik.springboot.alphaprintexpress.model.*;
import lombok.Data;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;


@Data
public class Calculator {


    private String priceType;

    private int widthProduct;
    private int heightProduct;
    private String chroma;
    private int quantityOfProduct; // Тираж

    private String namePaper;
    private int density;
    private int widthPaper;
    private int heightPaper;
    private double cutMarksDistance;

    private String nameLamination;
    private int microns;
    private List<String> postPrintingProcessing;
    private int bendingQuantity;
    private int foldingQuantity;
    private int perforationQuantity;
    private int drillingQuantity;






    public int cutting() {
        double widthProduct = this.widthProduct + cutMarksDistance;
        double heightProduct = this.heightProduct + cutMarksDistance;
        double widthPaper = this.widthPaper - 7.5;
        double heightPaper = this. heightPaper - 7.5;
        int products1 =  ((int) (widthPaper / widthProduct) * (int) (heightPaper / heightProduct));
        int products2 =  ((int) (widthPaper / heightProduct) * (int) (heightPaper / widthProduct));
        return Math.max(products1, products2);
    }

    public int quantityOfSheets() {
        int cuttingResult = cutting();
        if (cuttingResult == 0) return 0;
        if (quantityOfProduct % cuttingResult == 0) return quantityOfProduct / cuttingResult;
        else return quantityOfProduct / cuttingResult + 1;
    }

    public int price(List<PriceOfPrinting> priceOfPrintings,
                            List<PaperPrices> paperPrices,
                            List<PriceOfLamination> priceOfLaminations,
                            List<PostPrintingProcessing> postPrintingProcessings ) {

        int resultPrice;
        int cuttingResult = cutting(); //Изделий на листе
        int quantityOfSheets = quantityOfSheets(); //Количество листов
        this.quantityOfProduct = cuttingResult * quantityOfSheets; // Новый тираж!
        int pricePrinting;
        int paperPrice;
        int priceLamination = 0;
        double pricePostPrintingProcessings = 0.0;

        PriceOfPrinting priceOfPrinting_4_0 = priceOfPrintings.get(0);
        PriceOfPrinting priceOfPrinting_1_0 = priceOfPrintings.get(1);

        pricePrinting = switch (chroma) {
            case "4+0" -> pricePrinting(priceOfPrinting_4_0, quantityOfSheets);
            case "4+4" -> pricePrinting(priceOfPrinting_4_0, quantityOfSheets) * 2;
            case "4+1" ->
                    pricePrinting(priceOfPrinting_4_0, quantityOfSheets) + pricePrinting(priceOfPrinting_1_0, quantityOfSheets);
            case "1+0" -> pricePrinting(priceOfPrinting_1_0, quantityOfSheets);
            case "1+1" -> pricePrinting(priceOfPrinting_1_0, quantityOfSheets) * 2;
            default -> 0;
        };

        // Стоимость бумаги

        paperPrices = paperPrices.stream().filter(paper -> paper.getName().equals(namePaper)).toList();
        List<Integer> paperDensity = paperPrices.stream().map(PaperPrices::getDensity).toList();
        this.density = closestValue(paperDensity, density);
        if (priceType.equals("agency")) paperPrice = paperPrices.stream().filter(paper -> paper.getDensity() == density).toList().get(0).getPriceAgency();
        else paperPrice = paperPrices.stream().filter(paper -> paper.getDensity() == density).toList().get(0).getPrice();

        // Стоимость ламиниции
        if (!nameLamination.equals("Без ламинации")) {
            priceOfLaminations = priceOfLaminations.stream().filter(lam -> lam.getName().equals(nameLamination)).toList();
            List<Integer> lamMicrons = priceOfLaminations.stream().map(PriceOfLamination::getMicrons).toList();
            this.microns = closestValue(lamMicrons, microns);
            priceOfLaminations = priceOfLaminations.stream().filter(lam -> lam.getMicrons() == microns).toList();
            priceLamination = priceLamination(priceOfLaminations.get(0), quantityOfSheets);
        }

        if ((widthPaper > 487 || heightPaper > 487) && quantityOfSheets >= 50) {
            System.out.println(pricePrinting + " " + paperPrice + " " + priceLamination);
            pricePrinting *= 1.5;
            paperPrice *= 1.5;
            priceLamination *= 1.5;
        } else if (widthPaper > 487 || heightPaper > 487) {
            pricePrinting *= 2;
            paperPrice *= 2;
            priceLamination *= 2;
        }

        // Стоимость постпечатной обработки
        if (postPrintingProcessing.contains("Резка")) pricePostPrintingProcessings +=
                postPrintingProcessings.stream().filter(post -> post.getName().equals("Резка")).toList().get(0).getPrice();

        if (postPrintingProcessing.contains("Скругление углов")) pricePostPrintingProcessings +=
                postPrintingProcessings.stream().filter(post -> post.getName().equals("Скругление углов")).toList().get(0).getPrice();

        if (postPrintingProcessing.contains("Вырубка отверстия на бейдж")) pricePostPrintingProcessings +=
                postPrintingProcessings.stream().filter(post -> post.getName().equals("Вырубка отверстия на бейдж")).toList().get(0).getPrice();

        pricePostPrintingProcessings = pricePostPrintingProcessings
                + bendingQuantity * postPrintingProcessings.stream().filter(post -> post.getName().equals("Биговка")).toList().get(0).getPrice()
                + foldingQuantity * postPrintingProcessings.stream().filter(post -> post.getName().equals("Фальцовка")).toList().get(0).getPrice()
                + perforationQuantity * postPrintingProcessings.stream().filter(post -> post.getName().equals("Перфорация")).toList().get(0).getPrice()
                + drillingQuantity * postPrintingProcessings.stream().filter(post -> post.getName().equals("Сверление")).toList().get(0).getPrice()
        ;


//        return (pricePrinting + paperPrice + priceLamination + (int) Math.round(pricePostPrintingProcessings * cuttingResult)) * quantityOfSheets;
        return (int) Math.round((pricePrinting + paperPrice + priceLamination + pricePostPrintingProcessings * cuttingResult) * quantityOfSheets);
    }

    private int pricePrinting ( PriceOfPrinting priceOfPrinting, int quantityOfSheets) {
        if (priceType.equals("agency")) return priceOfPrinting.getCirculationUpTo1000();
        if (quantityOfSheets < 5) return priceOfPrinting.getCirculationUpTo1();
        else if (quantityOfSheets < 10) return priceOfPrinting.getCirculationUpTo5();
        else if (quantityOfSheets < 20) return priceOfPrinting.getCirculationUpTo10();
        else if (quantityOfSheets < 30) return priceOfPrinting.getCirculationUpTo20();
        else if (quantityOfSheets < 50) return priceOfPrinting.getCirculationUpTo30();
        else if (quantityOfSheets < 100) return priceOfPrinting.getCirculationUpTo50();
        else if (quantityOfSheets < 200) return priceOfPrinting.getCirculationUpTo100();
        else if (quantityOfSheets < 300) return priceOfPrinting.getCirculationUpTo200();
        else if (quantityOfSheets < 500) return priceOfPrinting.getCirculationUpTo300();
        else if (quantityOfSheets < 1000) return priceOfPrinting.getCirculationUpTo500();
        else return priceOfPrinting.getCirculationUpTo1000();

    }

    private int priceLamination ( PriceOfLamination priceOfLamination, int quantityOfSheets) {
        if (quantityOfSheets < 10) return priceOfLamination.getCirculationUpTo1();
        else if (quantityOfSheets < 25) return priceOfLamination.getCirculationUpTo10();
        else if (quantityOfSheets < 50) return priceOfLamination.getCirculationUpTo25();
        else if (quantityOfSheets < 100) return priceOfLamination.getCirculationUpTo50();
        else if (quantityOfSheets < 250) return priceOfLamination.getCirculationUpTo100();
        else if (quantityOfSheets < 500) return priceOfLamination.getCirculationUpTo250();
        else return priceOfLamination.getCirculationUpTo500();

    }

    private int closestValue (List<Integer> listValue, int value) {
        int min = Integer.MAX_VALUE;
        int res = 0;
        for (int v: listValue) {
            if (Math.abs(value - v)  <= min) {
                min = value - v;
                res = v;
            }
        }
        return res;
    }

}
