package com.zyumlik.springboot.alphaprintexpress.calculator.v2.application;

import java.util.Optional;
import java.util.function.Predicate;

/** Provides one detached snapshot for the tariffs required by the query's chroma, film and operations. */
public interface TariffSource {
    TariffLookup lookupForPricing(TariffLookup.Query query);

    /** A transactional source may skip the other rates once it knows the selected material cannot fit. */
    default TariffLookup lookupForPricing(TariffLookup.Query query, Predicate<Optional<String>> needsOtherRates) {
        return lookupForPricing(query);
    }
}
