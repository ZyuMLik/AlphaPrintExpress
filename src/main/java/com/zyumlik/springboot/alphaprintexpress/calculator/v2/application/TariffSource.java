package com.zyumlik.springboot.alphaprintexpress.calculator.v2.application;

/** Provides one detached snapshot for the tariffs required by the query's chroma, film and operations. */
public interface TariffSource {
    TariffLookup lookupForPricing(TariffLookup.Query query);
}
