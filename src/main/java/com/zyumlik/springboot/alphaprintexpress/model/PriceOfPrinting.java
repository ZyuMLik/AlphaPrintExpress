package com.zyumlik.springboot.alphaprintexpress.model;

import jakarta.persistence.*;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotEmpty;
import lombok.Data;

@Entity
@Table(name = "price_of_printing")
@Data
public class PriceOfPrinting {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private int id;

    @Column
    @NotEmpty(message = "Это обязательное поле!")
    private String chroma;

    @Column
    @Min(value = 1, message = "Не может быть бесплатным!")
    private int circulationUpTo1;

    @Column
    @Min(value = 1, message = "Не может быть бесплатным!")
    private int circulationUpTo5;

    @Column
    @Min(value = 1, message = "Не может быть бесплатным!")
    private int circulationUpTo10;

    @Column
    @Min(value = 1, message = "Не может быть бесплатным!")
    private int circulationUpTo20;

    @Column
    @Min(value = 1, message = "Не может быть бесплатным!")
    private int circulationUpTo30;

    @Column
    @Min(value = 1, message = "Не может быть бесплатным!")
    private int circulationUpTo50;

    @Column
    @Min(value = 1, message = "Не может быть бесплатным!")
    private int circulationUpTo100;

    @Column
    @Min(value = 1, message = "Не может быть бесплатным!")
    private int circulationUpTo200;

    @Column
    @Min(value = 1, message = "Не может быть бесплатным!")
    private int circulationUpTo300;

    @Column
    @Min(value = 1, message = "Не может быть бесплатным!")
    private int circulationUpTo500;

    @Column
    @Min(value = 1, message = "Не может быть бесплатным!")
    private int circulationUpTo1000;



}
