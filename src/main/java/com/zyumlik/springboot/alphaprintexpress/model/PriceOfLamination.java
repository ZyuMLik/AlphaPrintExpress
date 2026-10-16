package com.zyumlik.springboot.alphaprintexpress.model;

import jakarta.persistence.*;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotEmpty;
import lombok.Data;

@Entity
@Table(name = "price_of_lamination")
@Data
public class PriceOfLamination {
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

}


