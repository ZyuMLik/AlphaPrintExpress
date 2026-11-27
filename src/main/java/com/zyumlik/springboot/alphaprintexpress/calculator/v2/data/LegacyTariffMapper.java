package com.zyumlik.springboot.alphaprintexpress.calculator.v2.data;

import com.zyumlik.springboot.alphaprintexpress.calculator.v2.application.TariffCatalog;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.Pricing;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.TariffContext;
import com.zyumlik.springboot.alphaprintexpress.model.PaperPrices;
import com.zyumlik.springboot.alphaprintexpress.model.PostPrintingProcessing;
import com.zyumlik.springboot.alphaprintexpress.model.PriceOfLamination;
import com.zyumlik.springboot.alphaprintexpress.model.PriceOfLaminationAgency;
import com.zyumlik.springboot.alphaprintexpress.model.PriceOfPrinting;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Optional;

final class LegacyTariffMapper {
    private static final Map<String, TariffContext.PrintSide> PRINT_SIDES = Map.of(
            "4+0", TariffContext.PrintSide.COLOR,
            "1+0", TariffContext.PrintSide.MONOCHROME);

    private static final Map<String, Pricing.Operation> OPERATIONS = Map.of(
            "Резка", Pricing.Operation.CUTTING,
            "Скругление углов", Pricing.Operation.ROUND_CORNERS,
            "Вырубка отверстия на бейдж", Pricing.Operation.BADGE_HOLE,
            "Биговка", Pricing.Operation.CREASING,
            "Фальцовка", Pricing.Operation.FOLDING,
            "Перфорация", Pricing.Operation.PERFORATION,
            "Сверление", Pricing.Operation.DRILLING);

    private LegacyTariffMapper() {}

    static TariffCatalog.PaperRate paper(PaperPrices row, TariffContext.Type type) {
        String key = "paper_prices:" + row.getId();
        var rate = type == TariffContext.Type.AGENCY
                ? new TariffContext.Rate(key + ":price_agency", BigDecimal.valueOf(row.getPriceAgency()))
                : new TariffContext.Rate(key + ":price", BigDecimal.valueOf(row.getPrice()));
        return new TariffCatalog.PaperRate(key, row.getName(), row.getDensity(), row.getFormat(), rate);
    }

    static TariffCatalog.PrintingRate printing(PriceOfPrinting row) {
        String key = "price_of_printing:" + row.getId();
        var tier1000 = tier(key, 1000, row.getCirculationUpTo1000());
        var tiers = List.of(
                tier(key, 1, row.getCirculationUpTo1()),
                tier(key, 5, row.getCirculationUpTo5()),
                tier(key, 10, row.getCirculationUpTo10()),
                tier(key, 20, row.getCirculationUpTo20()),
                tier(key, 30, row.getCirculationUpTo30()),
                tier(key, 50, row.getCirculationUpTo50()),
                tier(key, 100, row.getCirculationUpTo100()),
                tier(key, 200, row.getCirculationUpTo200()),
                tier(key, 300, row.getCirculationUpTo300()),
                tier(key, 500, row.getCirculationUpTo500()),
                tier1000);
        var side = Optional.ofNullable(row.getChroma()).map(code -> PRINT_SIDES.get(code.replaceAll("\\s+", "")));
        return new TariffCatalog.PrintingRate(key, row.getChroma(), side, tiers, tier1000.perSheet());
    }

    static TariffCatalog.FilmRate standardLamination(PriceOfLamination row) {
        String key = "price_of_lamination:" + row.getId();
        return new TariffCatalog.FilmRate(key, row.getName(), row.getMicrons(),
                filmTiers(key, row.getCirculationUpTo1(), row.getCirculationUpTo10(), row.getCirculationUpTo25(),
                        row.getCirculationUpTo50(), row.getCirculationUpTo100(), row.getCirculationUpTo250(),
                        row.getCirculationUpTo500()));
    }

    static TariffCatalog.FilmRate agencyLamination(PriceOfLaminationAgency row) {
        String key = "price_of_lamination_agency:" + row.getId();
        return new TariffCatalog.FilmRate(key, row.getName(), row.getMicrons(),
                filmTiers(key, row.getCirculationUpTo1(), row.getCirculationUpTo10(), row.getCirculationUpTo25(),
                        row.getCirculationUpTo50(), row.getCirculationUpTo100(), row.getCirculationUpTo250(),
                        row.getCirculationUpTo500()));
    }

    static TariffCatalog.FinishingRate finishing(PostPrintingProcessing row) {
        String key = "post_printing_processing:" + row.getId();
        double rubles = row.getPrice();
        var rate = Double.isFinite(rubles)
                ? Optional.of(new TariffContext.Rate(key, BigDecimal.valueOf(rubles)))
                : Optional.<TariffContext.Rate>empty();
        return new TariffCatalog.FinishingRate(key, row.getName(), row.getServiceType(),
                Optional.ofNullable(row.getName()).map(OPERATIONS::get), rate);
    }

    private static List<TariffContext.Tier> filmTiers(
            String key, int tier1, int tier10, int tier25, int tier50, int tier100, int tier250, int tier500) {
        return List.of(tier(key, 1, tier1), tier(key, 10, tier10), tier(key, 25, tier25), tier(key, 50, tier50),
                tier(key, 100, tier100), tier(key, 250, tier250), tier(key, 500, tier500));
    }

    private static TariffContext.Tier tier(String key, int minimumSheets, int rubles) {
        return new TariffContext.Tier(minimumSheets,
                new TariffContext.Rate(key + ":" + minimumSheets, BigDecimal.valueOf(rubles)));
    }
}
