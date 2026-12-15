package com.zyumlik.springboot.alphaprintexpress.dto;

import com.zyumlik.springboot.alphaprintexpress.dto.AgencyLaminationTariffUpdate.Prices;

public record AgencyLaminationTariffRow(int id, String name, int microns, Prices prices) {
}
