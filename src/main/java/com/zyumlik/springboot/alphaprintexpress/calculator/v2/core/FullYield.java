package com.zyumlik.springboot.alphaprintexpress.calculator.v2.core;

import java.util.Optional;

import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.Pricing.PriceBasis.PRODUCTION;

/** Additional production quote bound to the original order and its production variant. */
public final class FullYield {
    public sealed interface Outcome permits Calculated, Unavailable {}

    public record Calculated(OrderCalculator.Planned production, int additionalQuantity,
                             FinishedOrderMass.Result mass) implements Outcome {
        public int quantity() {
            return production.plan().quantity();
        }
    }

    public enum Unavailable implements Outcome { QUANTITY_LIMIT_EXCEEDED, PLAN_UNAVAILABLE }

    private final OrderCalculator.Request original;
    private final OrderCalculator.Planned originalProduction;
    private final Outcome outcome;

    private FullYield(OrderCalculator.Request original, OrderCalculator.Planned originalProduction, Outcome outcome) {
        this.original = original;
        this.originalProduction = originalProduction;
        this.outcome = outcome;
    }

    public Outcome outcome() {
        return outcome;
    }

    void requireSource(OrderCalculator.Request request, OrderCalculator.Variant production) {
        if (!original.matchesCalculation(request) || production != originalProduction) {
            throw new IllegalArgumentException("The full yield must belong to the original production variant");
        }
    }

    static Optional<FullYield> calculate(OrderCalculator.Request order, OrderCalculator.Planned actual,
                                         PricingEngine pricing, PricingEngine.Settings settings) {
        var source = actual.plan();
        if (!source.canPriceProduction(order)) {
            return Optional.empty();
        }
        long capacity = source.layout().capacity();
        int sheets = source.requiredSheets();
        if (capacity > Integer.MAX_VALUE / sheets) {
            return Optional.of(new FullYield(order, actual, Unavailable.QUANTITY_LIMIT_EXCEEDED));
        }
        int quantity = (int) (capacity * sheets);
        if (quantity == order.quantity()) {
            return Optional.empty();
        }

        OrderCalculator.Plan plan;
        try {
            plan = source.withFullQuantity(order, quantity);
        } catch (IllegalArgumentException incompatible) {
            return Optional.of(new FullYield(order, actual, Unavailable.PLAN_UNAVAILABLE));
        }
        var expanded = order.withQuantity(quantity);
        var price = pricing.calculate(expanded, plan, PRODUCTION, settings).price();
        var production = new OrderCalculator.Planned(plan, price, actual.warnings());
        var calculated = new Calculated(production, quantity - order.quantity(),
                OrderCalculator.massFor(expanded, production));
        return Optional.of(new FullYield(order, actual, calculated));
    }
}
