package com.zyumlik.springboot.alphaprintexpress.model;

import jakarta.persistence.*;
import jakarta.validation.constraints.NotEmpty;
import lombok.Data;

@Entity
@Table(name = "post_printing_processing")
@Data
public class PostPrintingProcessing {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column
    private int id;

    @Column(name = "name")
    @NotEmpty(message = "Это обязательное поле!")
    private String name;

    @Column(name = "service_type")
    @NotEmpty(message = "Это обязательное поле!")
    private String serviceType; // плотность

    @Column(name = "price")
    @NotEmpty(message = "Это обязательное поле!")
    private double price;
}
