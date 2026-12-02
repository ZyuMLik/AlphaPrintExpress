package com.zyumlik.springboot.alphaprintexpress.calculator.v2.application;

/** Provides one detached tariff snapshot for pricing the applicable variants of an order. */
public interface TariffSource {
    TariffLookup lookupForPricing(TariffLookup.Query query);
}
