package com.zyumlik.springboot.alphaprintexpress.calculator.v2.application;

import com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.PricingEngine;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.TariffContext;

import java.security.Principal;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/** Server-side permission checks. The application supplies the authenticated principal, if any. */
public interface CalculatorAccessPolicy {
    boolean permits(Optional<Principal> principal, Action action);

    enum Action {
        PRO_MODE, AGENCY_PRICE_LIST, MANUAL_ROLL_WIDTH, FORCED_PRODUCT_ORIENTATION, MANUAL_LONG_SHEET_MULTIPLIER,
        MANUAL_SHEET_SIZE, MANUAL_CUT_INTERVAL
    }

    enum ManualOverride {
        ROLL_WIDTH(Action.MANUAL_ROLL_WIDTH),
        PRODUCT_ORIENTATION(Action.FORCED_PRODUCT_ORIENTATION),
        LONG_SHEET_MULTIPLIER(Action.MANUAL_LONG_SHEET_MULTIPLIER),
        SHEET_SIZE(Action.MANUAL_SHEET_SIZE),
        CUT_INTERVAL(Action.MANUAL_CUT_INTERVAL);

        private final Action action;

        ManualOverride(Action action) {
            this.action = action;
        }
    }

    /** Preliminary permission for an action in one mode. Order validation still applies. */
    default boolean permitsOverride(Optional<Principal> principal, PricingEngine.Mode mode, ManualOverride override) {
        return mode == PricingEngine.Mode.PRO && permits(principal, override.action);
    }

    /** Combines permission checks with the independent constraints of the requested calculation mode. */
    default boolean permitsCalculation(Optional<Principal> principal, PricingEngine.Mode mode, TariffContext.Type priceList,
                                       Set<ManualOverride> overrides) {
        Objects.requireNonNull(principal, "principal");
        Objects.requireNonNull(mode, "mode");
        Objects.requireNonNull(priceList, "priceList");
        var requested = Set.copyOf(overrides);
        if (mode == PricingEngine.Mode.STANDARD && !requested.isEmpty()) {
            return false;
        }
        return (mode != PricingEngine.Mode.PRO || permits(principal, Action.PRO_MODE))
                && (priceList != TariffContext.Type.AGENCY || permits(principal, Action.AGENCY_PRICE_LIST))
                && requested.stream().allMatch(override -> permitsOverride(principal, mode, override));
    }
}
