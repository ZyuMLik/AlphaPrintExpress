package com.zyumlik.springboot.alphaprintexpress.model.Calculator;

import com.zyumlik.springboot.alphaprintexpress.model.*;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.util.ArrayList;
import java.util.List;

@EqualsAndHashCode(callSuper = true)
@Data
public class CalculatorBrochures extends Calculator {

//    private String priceType;

    // Общие характиристики брошюры
    private int widthProduct;
    private int heightProduct;
    private int quantityOfProduct; // Тираж
    private String methodOfAssembly; // Метод сборки
    private String sideOfAssembly; // Сторона сборки
    private List<String> postPrintingProcessing = new ArrayList<>();



    // Характиристики обложки
    private String chromaCover;
    private String namePaperCover;
    private int densityCover;
    private int widthPaperCover;
    private int heightPaperCover;
    private String nameLaminationCover;
    private int micronsCover;

    // Характиристики блока
    private String chromaBlock;
    private int quantityPagesOfBlock;
    private String namePaperBlock;
    private int densityBlock;
    private int widthPaperBlock;
    private int heightPaperBlock;
    private String nameLaminationBlock;
    private int micronsBlock;




    @Override
    public int cutting() {
        double widthProduct = this.widthProduct;
        double heightProduct = this.heightProduct;
        if (sideOfAssembly.equals("longSide")
                && methodOfAssembly.equals("Переплет скобой")
                && (heightProduct > widthProduct)) {
            widthProduct = widthProduct * 2 + 3;
            heightProduct = heightProduct + 3;
        } else if (sideOfAssembly.equals("longSide")
                && methodOfAssembly.equals("Переплет скобой")) {
            heightProduct = heightProduct * 2 + 3;
            widthProduct = widthProduct + 3;

        } else if (methodOfAssembly.equals("Переплет скобой")
                && (heightProduct > widthProduct)) {
            heightProduct = heightProduct * 2 + 3;
            widthProduct = widthProduct + 3;
        } else if (methodOfAssembly.equals("Переплет скобой")) {
            widthProduct = widthProduct * 2 + 3;
            heightProduct = heightProduct + 3;

        } else {
            heightProduct = heightProduct + 3;
            widthProduct = widthProduct + 3;
        }


        double widthPaper = this.widthPaperCover - 7.5;
        double heightPaper = this. heightPaperCover - 7.5;
        int productsBlock1 =  ((int) (widthPaper / widthProduct) * (int) (heightPaper / heightProduct));
        int productsBlock2 =  ((int) (widthPaper / heightProduct) * (int) (heightPaper / widthProduct));
        widthPaper = this.widthPaperBlock - 7.5;
        heightPaper = this. heightPaperBlock - 7.5;
        int productsCover1 =  ((int) (widthPaper / widthProduct) * (int) (heightPaper / heightProduct));
        int productsCover2 =  ((int) (widthPaper / heightProduct) * (int) (heightPaper / widthProduct));
//        if (methodOfAssembly.equals("Переплет мет. пруж")) {
////            productsBlock1 *= 2;
////            productsBlock2 *= 2;
////            productsCover1 *= 2;
////            productsCover2 *= 2;
//            return Math.min(Math.max(productsCover1, productsCover2) * 2, Math.max(productsBlock1, productsBlock2) * 2);
//        }
        return Math.min(Math.max(productsCover1, productsCover2), Math.max(productsBlock1, productsBlock2));
    }

    public int quantityOfSheetsCover() {
        int cuttingResult = cutting();
        if (cuttingResult == 0) return 0;
        if (methodOfAssembly.equals("Переплет мет. пруж") || methodOfAssembly.equals("Без сборки")) {
            if (cuttingResult % 2 != 0) cuttingResult = cuttingResult / 2 + 1;
            else cuttingResult /= 2;
        }
        if (quantityOfProduct % cuttingResult == 0) return quantityOfProduct / cuttingResult;
        else return quantityOfProduct / cuttingResult + 1;
    }
    public int quantityOfSheetsBlock() {
        if (methodOfAssembly.equals("Переплет скобой") && quantityPagesOfBlock % 4 != 0) {
            this.quantityPagesOfBlock += 4 - quantityPagesOfBlock % 4; // Проверка чтобы количество страниц в блоке было всегда кратно 4
            return quantityOfSheetsCover()  * quantityPagesOfBlock / 4;
        } else if (methodOfAssembly.equals("Переплет скобой")) {
            return quantityOfSheetsCover()  * quantityPagesOfBlock / 4;
        }  else if (quantityPagesOfBlock % 2 != 0) this.quantityPagesOfBlock += 1; // Проверка чтобы количество страниц в блоке было всегда кратно 2
        if (cutting() == 1) return quantityOfSheetsCover() * quantityPagesOfBlock / 2;
        if (quantityOfSheetsCover() * quantityPagesOfBlock % 4 != 0) return quantityOfSheetsCover() * quantityPagesOfBlock / 4 + 1;
        return quantityOfSheetsCover() * quantityPagesOfBlock / 4;
    }

    @Override
    public double price(List<PriceOfPrinting> priceOfPrintings,
                     List<PaperPrices> paperPrices,
                     List<PriceOfLamination> priceOfLaminations,
                     List<PostPrintingProcessing> postPrintingProcessings) {

        int cuttingResult = cutting(); //Изделий на листе
        int quantityOfSheetsCover = quantityOfSheetsCover(); //Количество печатных листов для обложки
        int quantityOfSheetsBlock = quantityOfSheetsBlock(); //Количество печатных листов для блока
        if (quantityOfSheetsCover == 0 || quantityOfSheetsBlock == 0) return 0;
        int quantityOfSheetsAll = quantityOfSheetsBlock + quantityOfSheetsCover; //Количество печатных листов для обложки + блока

//        System.out.println("==================");
//        System.out.println(quantityOfSheetsCover + " <--- обложка -quantityOfSheets- блок --->  " + quantityOfSheetsBlock);


        double pricePrintingCover;
        double pricePrintingBlock;
        double paperPriceCover;
        double paperPriceBlock;
        double priceLaminationCover = 0;
        double priceLaminationBlock = 0;
        double pricePostPrintingProcessings = 0.0;


        // Стоимость печати
        PriceOfPrinting priceOfPrinting_4_0 = priceOfPrintings.get(0);
        PriceOfPrinting priceOfPrinting_1_0 = priceOfPrintings.get(1);

        pricePrintingCover = pricePrinting(chromaCover, priceOfPrinting_4_0, priceOfPrinting_1_0, quantityOfSheetsCover);
        pricePrintingBlock = pricePrinting(chromaBlock, priceOfPrinting_4_0, priceOfPrinting_1_0, quantityOfSheetsBlock);


//        System.out.println(pricePrintingCover + "  <--- обложка -pricePrinting- блок --->  " + pricePrintingBlock);

        // Стоимость бумаги
        List<Integer> paperDensity;
        List<PaperPrices> paperPricesCover;
        List<PaperPrices> paperPricesBlock;
        paperPricesCover = paperPrices.stream().filter(paper -> paper.getName().equals(namePaperCover)).toList();
        paperDensity = paperPricesCover.stream().map(PaperPrices::getDensity).toList();
        this.densityCover = closestValue(paperDensity, densityCover);
        if (priceType.equals("agency")) paperPriceCover = paperPricesCover.stream().filter(paper -> paper.getDensity() == densityCover).toList().get(0).getPriceAgency();
        else paperPriceCover = paperPricesCover.stream().filter(paper -> paper.getDensity() == densityCover).toList().get(0).getPrice();

        paperPricesBlock = paperPrices.stream().filter(paper -> paper.getName().equals(namePaperBlock)).toList();
        paperDensity = paperPricesBlock.stream().map(PaperPrices::getDensity).toList();
        this.densityBlock = closestValue(paperDensity, densityBlock);
        if (priceType.equals("agency")) paperPriceBlock = paperPricesBlock.stream().filter(paper -> paper.getDensity() == densityBlock).toList().get(0).getPriceAgency();
        else paperPriceBlock = paperPricesBlock.stream().filter(paper -> paper.getDensity() == densityBlock).toList().get(0).getPrice();


//        System.out.println(paperPriceCover + " <--- обложка -paperPrice- блок --->  " + paperPriceBlock);


        // Стоимость ламиниции
        List<Integer> lamMicrons;
        List<PriceOfLamination> priceOfLaminationsCover;
        List<PriceOfLamination> priceOfLaminationsBlock;
        if (!nameLaminationCover.equals("Без ламинации")) {
            priceOfLaminationsCover = priceOfLaminations.stream().filter(lam -> lam.getName().equals(nameLaminationCover)).toList();
            lamMicrons = priceOfLaminationsCover.stream().map(PriceOfLamination::getMicrons).toList();
            this.micronsCover = closestValue(lamMicrons, micronsCover);
            priceOfLaminationsCover = priceOfLaminationsCover.stream().filter(lam -> lam.getMicrons() == micronsCover).toList();
            priceLaminationCover = priceLamination(priceOfLaminationsCover.get(0), quantityOfSheetsCover);
        }
        if (!nameLaminationBlock.equals("Без ламинации")) {
            priceOfLaminationsBlock = priceOfLaminations.stream().filter(lam -> lam.getName().equals(nameLaminationBlock)).toList();
            lamMicrons = priceOfLaminationsBlock.stream().map(PriceOfLamination::getMicrons).toList();
            this.micronsBlock = closestValue(lamMicrons, micronsBlock);
            priceOfLaminationsBlock = priceOfLaminationsBlock.stream().filter(lam -> lam.getMicrons() == micronsBlock).toList();
            priceLaminationBlock = priceLamination(priceOfLaminationsBlock.get(0), quantityOfSheetsBlock);
        }

//        System.out.println(priceLaminationCover + " <--- обложка -priceLamination- блок --->  " + priceLaminationBlock);

        // Стоимость постпечатной обработки

        if (methodOfAssembly.equals("Переплет скобой")) {
            pricePostPrintingProcessings = pricePostPrintingProcessings
                    + (pricePostPrintingProcessings(postPrintingProcessings, "Резка") * ((double) quantityPagesOfBlock / 4 + 1))
                    + (pricePostPrintingProcessings(postPrintingProcessings, "Биговка") * ((double) quantityPagesOfBlock / 4 + 1))
                    + (pricePostPrintingProcessings(postPrintingProcessings, "Переплет скобой") * 2);

            if (postPrintingProcessing.contains("Квадрачение корешка")) pricePostPrintingProcessings +=
                    pricePostPrintingProcessings(postPrintingProcessings, "Квадрачение корешка");
        }
        if (methodOfAssembly.equals("Переплет мет. пруж")) {
            int sideForAssembly;
            if (sideOfAssembly.equals("longSide")) sideForAssembly = Math.max(widthProduct, heightProduct);
            else sideForAssembly = Math.min(widthProduct, heightProduct);

            pricePostPrintingProcessings = pricePostPrintingProcessings
                    + (pricePostPrintingProcessings(postPrintingProcessings, "Резка") * ((double) quantityPagesOfBlock / 4 + 1))
                    + ((double) sideForAssembly / 10 * pricePostPrintingProcessings(
                            postPrintingProcessings, "Переплет мет. пруж",
                    (int) (quantityPagesOfBlock / (densityBlock == 80 ? 2 : 0.6) + 2))) // Проверяем плотность бумаги блока
                    + (pricePostPrintingProcessings(postPrintingProcessings, "Перфорация") * (quantityPagesOfBlock / 2 + 2))
            ;
        }
        if (methodOfAssembly.equals("Без сборки")) {
            pricePostPrintingProcessings = pricePostPrintingProcessings
                    + (pricePostPrintingProcessings(postPrintingProcessings, "Резка") * ((double) quantityPagesOfBlock / 2 + 2));
        }

//        System.out.println(pricePostPrintingProcessings + " <--- pricePostPrintingProcessings");

        return
                (pricePrintingCover + paperPriceCover + priceLaminationCover) * quantityOfSheetsCover
                + (pricePrintingBlock + paperPriceBlock + priceLaminationBlock) * quantityOfSheetsBlock
                + pricePostPrintingProcessings * quantityOfProduct
                ;
    }



}
