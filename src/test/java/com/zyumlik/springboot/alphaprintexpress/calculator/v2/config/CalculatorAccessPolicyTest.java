package com.zyumlik.springboot.alphaprintexpress.calculator.v2.config;

import com.zyumlik.springboot.alphaprintexpress.calculator.v2.application.CalculatorAccessPolicy;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.application.CalculatorAccessPolicy.Action;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.application.CalculatorAccessPolicy.ManualOverride;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.PricingEngine;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.TariffContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.security.Principal;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.PricingEngine.Mode.PRO;
import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.PricingEngine.Mode.STANDARD;
import static com.zyumlik.springboot.alphaprintexpress.calculator.v2.core.TariffContext.Type.AGENCY;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CalculatorAccessPolicyTest {
    private static final ApplicationContextRunner CONTEXT = new ApplicationContextRunner()
            .withUserConfiguration(CalculatorTechnologyConfiguration.class);
    private static final Optional<Principal> ANONYMOUS = Optional.empty();
    private static final Optional<Principal> AUTHENTICATED = Optional.of(() -> "synthetic-principal");

    @Test
    void bothModesAndPriceListsArePublicWithoutRequiringAuthentication() {
        CONTEXT.run(context -> {
            var policy = context.getBean(CalculatorAccessPolicy.class);
            for (var subject : List.of(ANONYMOUS, AUTHENTICATED)) {
                for (var mode : PricingEngine.Mode.values()) {
                    for (var list : TariffContext.Type.values()) {
                        assertTrue(policy.permitsCalculation(subject, mode, list, Set.of()));
                    }
                }
                assertTrue(policy.permitsCalculation(subject, PRO, AGENCY, EnumSet.allOf(ManualOverride.class)));
            }
        });
    }

    @ParameterizedTest
    @EnumSource(ManualOverride.class)
    void standardCannotUseProOverridesEvenWithPermission(ManualOverride override) {
        CONTEXT.run(context -> {
            var policy = context.getBean(CalculatorAccessPolicy.class);
            assertFalse(policy.permitsCalculation(ANONYMOUS, STANDARD, AGENCY, Set.of(override)));
            assertFalse(policy.permitsCalculation(AUTHENTICATED, STANDARD, AGENCY, Set.of(override)));
            assertTrue(policy.permitsCalculation(ANONYMOUS, PRO, AGENCY, Set.of(override)));
        });
    }

    @Test
    void theRequestedModeCannotElevateAnonymousPermissionsAndPolicyIsReplaceable() {
        CalculatorAccessPolicy restrictive = (principal, action) -> action != Action.PRO_MODE || principal.isPresent();
        CONTEXT.withBean(CalculatorAccessPolicy.class, () -> restrictive).run(context -> {
            var policy = context.getBean(CalculatorAccessPolicy.class);
            assertSame(restrictive, policy);
            assertFalse(policy.permitsCalculation(ANONYMOUS, PRO, AGENCY, Set.of()));
            assertFalse(policy.permitsCalculation(ANONYMOUS, PRO, AGENCY, Set.of(ManualOverride.ROLL_WIDTH)));
            assertTrue(policy.permitsCalculation(ANONYMOUS, STANDARD, AGENCY, Set.of()));
            assertTrue(policy.permitsCalculation(AUTHENTICATED, PRO, AGENCY, Set.of(ManualOverride.ROLL_WIDTH)));
        });
    }

    @ParameterizedTest
    @EnumSource(ManualOverride.class)
    void individualOverridesCanBeDeniedIndependently(ManualOverride denied) {
        var action = switch (denied) {
            case ROLL_WIDTH -> Action.MANUAL_ROLL_WIDTH;
            case PRODUCT_ORIENTATION -> Action.FORCED_PRODUCT_ORIENTATION;
            case LONG_SHEET_MULTIPLIER -> Action.MANUAL_LONG_SHEET_MULTIPLIER;
            case SHEET_SIZE -> Action.MANUAL_SHEET_SIZE;
            case CUT_INTERVAL -> Action.MANUAL_CUT_INTERVAL;
        };
        CalculatorAccessPolicy policy = (principal, requested) -> requested != action;
        for (var override : ManualOverride.values()) {
            var allowed = policy.permitsCalculation(AUTHENTICATED, PRO, AGENCY, Set.of(override));
            if (override == denied) {
                assertFalse(allowed);
            } else {
                assertTrue(allowed);
            }
        }
        assertTrue(policy.permitsCalculation(AUTHENTICATED, PRO, AGENCY, Set.of()));
    }

    @Test
    void agencyPermissionIsIndependentOfProPermission() {
        CalculatorAccessPolicy policy = (principal, action) -> action != Action.AGENCY_PRICE_LIST;
        assertFalse(policy.permitsCalculation(ANONYMOUS, STANDARD, AGENCY, Set.of()));
        assertFalse(policy.permitsCalculation(AUTHENTICATED, PRO, AGENCY, Set.of()));
        assertTrue(policy.permitsCalculation(ANONYMOUS, PRO, TariffContext.Type.STANDARD,
                Set.of(ManualOverride.PRODUCT_ORIENTATION)));
    }
}
