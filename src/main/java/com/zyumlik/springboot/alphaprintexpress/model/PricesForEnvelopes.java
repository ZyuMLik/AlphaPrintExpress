package com.zyumlik.springboot.alphaprintexpress.model;

import jakarta.persistence.*;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotEmpty;
import lombok.Data;

@Entity
@Table(name = "prices_for_envelopes")
@Data
public class PricesForEnvelopes {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column
    private int id;

    @Column(name = "name")
    @NotEmpty(message = "Это обязательное поле!")
    private String name;

    @Column(name = "density")
    @Min(value = 1, message = "Укажите плотность конверта!")
    private int density; // плотность

    @Column(name = "format")
    @NotEmpty(message = "Это обязательное поле!")
    private String format;

    @Column(name = "price")
    @Min(value = 1, message = "Не может быть бесплатным!")
    private int price;
}
