package com.zyumlik.springboot.alphaprintexpress.model;

import jakarta.persistence.*;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotEmpty;
import lombok.Data;

@Entity
@Table(name = "price_of_lamination_agency")
@Data
public class PriceOfLaminationAgency {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private int id;

    @Column
    @NotEmpty(message = "Это обязательное поле!")
    private String name;

    @Column
    @Min(value = 1, message = "Не может быть меньше микрона!")
    private int microns;

    @Column
    @Min(value = 1, message = "Не может быть бесплатным!")
    private int circulationUpTo1;

    @Column
    @Min(value = 1, message = "Не может быть бесплатным!")
    private int circulationUpTo10;

    @Column
    @Min(value = 1, message = "Не может быть бесплатным!")
    private int circulationUpTo25;

    @Column
    @Min(value = 1, message = "Не может быть бесплатным!")
    private int circulationUpTo50;

    @Column
    @Min(value = 1, message = "Не может быть бесплатным!")
    private int circulationUpTo100;

    @Column
    @Min(value = 1, message = "Не может быть бесплатным!")
    private int circulationUpTo250;

    @Column
    @Min(value = 1, message = "Не может быть бесплатным!")
    private int circulationUpTo500;

    public PriceOfLamination priceOfLaminationAgencyConvertToPriceOfLamination () {
        PriceOfLamination priceOfLamination = new PriceOfLamination();

        priceOfLamination.setId(id);
        priceOfLamination.setName(name);
        priceOfLamination.setMicrons(microns);
        priceOfLamination.setCirculationUpTo1(circulationUpTo1);
        priceOfLamination.setCirculationUpTo10(circulationUpTo10);
        priceOfLamination.setCirculationUpTo25(circulationUpTo25);
        priceOfLamination.setCirculationUpTo50(circulationUpTo50);
        priceOfLamination.setCirculationUpTo100(circulationUpTo100);
        priceOfLamination.setCirculationUpTo250(circulationUpTo250);
        priceOfLamination.setCirculationUpTo500(circulationUpTo500);

        return priceOfLamination;
    };
}
