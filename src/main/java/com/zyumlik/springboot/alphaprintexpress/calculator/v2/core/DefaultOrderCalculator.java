package com.zyumlik.springboot.alphaprintexpress.calculator.v2.core;

import java.util.Objects;
import java.util.Optional;

/** Coordinates the planner and pricing engine using a fixed context. */
final class DefaultOrderCalculator implements OrderCalculator {
    private final ProductionPlanner planner;
    private final ProductionPlanner.Technology technology;
    private final PricingEngine pricing = new PricingEngine();
    private final PricingEngine.Settings pricingSettings;

    DefaultOrderCalculator(ProductionPlanner.Technology technology, CompatibilityProfile profile,
                           PricingEngine.Settings pricingSettings) {
        this.technology = Objects.requireNonNull(technology, "technology");
        this.planner = new ProductionPlanner(profile);
        this.pricingSettings = Objects.requireNonNull(pricingSettings, "pricingSettings");
    }

    @Override
    public Result calculate(Request request) {
        var planning = planner.plan(request, technology);
        var warning = planning.rollWidthWarning();
        var production = priceVariant(request, planning.production(), Pricing.PriceBasis.PRODUCTION, warning);
        var commercial = planning.commercial()
                .map(outcome -> priceVariant(request, outcome, Pricing.PriceBasis.COMMERCIAL, warning));
        var fullYield = production instanceof Planned actual
                ? FullYield.calculate(request, actual, pricing, pricingSettings) : Optional.<FullYield>empty();
        return new Result(request, production, commercial, warning, fullYield);
    }

    private Variant priceVariant(Request request, ProductionPlanner.Outcome outcome, Pricing.PriceBasis basis,
                                 Optional<CalculationIssue> warning) {
        if (outcome instanceof ProductionPlanner.Planned planned) {
            var plan = planned.plan();
            return new Planned(plan, pricing.calculate(request, plan, basis, pricingSettings).price(), planned.warnings());
        }
        var failure = (ProductionPlanner.Failed) outcome;
        return new NoPlan(failure, request, warning);
    }
}
