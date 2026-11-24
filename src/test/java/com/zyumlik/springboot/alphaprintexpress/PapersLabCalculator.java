package com.zyumlik.springboot.alphaprintexpress;

import com.zyumlik.springboot.alphaprintexpress.controller.CalculatorController;
import com.zyumlik.springboot.alphaprintexpress.controller.REST.CalculatorRestController;
import com.zyumlik.springboot.alphaprintexpress.model.Calculator.PlotterCircles;
import com.zyumlik.springboot.alphaprintexpress.model.PaperPrices;
import com.zyumlik.springboot.alphaprintexpress.model.PostPrintingProcessing;
import com.zyumlik.springboot.alphaprintexpress.model.PriceOfLamination;
import com.zyumlik.springboot.alphaprintexpress.model.PriceOfLaminationAgency;
import com.zyumlik.springboot.alphaprintexpress.model.PriceOfPrinting;
import com.zyumlik.springboot.alphaprintexpress.service.PlotterCirclesService;
import com.zyumlik.springboot.alphaprintexpress.service.PricesService.PricesService;
import java.util.List;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;

@TestConfiguration(proxyBeanMethods = false)
@Import({CalculatorController.class, CalculatorRestController.class})
class PapersLabCalculator {
    @Bean
    PricesService<PaperPrices> labPaperPrices() {
        var paper = new PaperPrices();
        paper.setName("Titan, мел. TITAN");
        paper.setDensity(300);
        paper.setPrice(10);
        return new FixturePrices<>(List.of(paper));
    }

    @Bean
    PricesService<PriceOfPrinting> labPrintingPrices() {
        return new FixturePrices<>(List.of(new PriceOfPrinting(), new PriceOfPrinting()));
    }

    @Bean
    PricesService<PriceOfLamination> labLaminationPrices() {
        return new FixturePrices<>(List.of());
    }

    @Bean
    PricesService<PriceOfLaminationAgency> labAgencyPrices() {
        return new FixturePrices<>(List.of());
    }

    @Bean
    PricesService<PostPrintingProcessing> labProcessingPrices() {
        return new FixturePrices<>(List.of("Резка", "Биговка", "Переплет скобой", "Фальцовка", "Перфорация", "Сверление")
                .stream().map(name -> {
                    var operation = new PostPrintingProcessing();
                    operation.setName(name);
                    operation.setPrice(1);
                    return operation;
                }).toList());
    }

    @Bean
    PlotterCirclesService labPlotter() {
        return new PlotterCirclesService() {
            public List<PlotterCircles> getAllPlotterCircles() { return List.of(); }
            public void savePlotterCircles(PlotterCircles row) { throw new UnsupportedOperationException(); }
            public PlotterCircles getPlotterCircles(int id) { throw new UnsupportedOperationException(); }
            public void deletePlotterCircles(int id) { throw new UnsupportedOperationException(); }
        };
    }

    private record FixturePrices<T>(List<T> rows) implements PricesService<T> {
        public List<T> getAllPrice() { return rows; }
        public void savePrice(T row) { throw new UnsupportedOperationException(); }
        public T getPrice(int id) { throw new UnsupportedOperationException(); }
        public void deletePrice(int id) { throw new UnsupportedOperationException(); }
    }
}
