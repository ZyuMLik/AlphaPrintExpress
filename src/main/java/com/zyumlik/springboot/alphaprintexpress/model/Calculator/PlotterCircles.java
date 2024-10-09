package com.zyumlik.springboot.alphaprintexpress.model.Calculator;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import jakarta.persistence.*;
import jakarta.validation.constraints.NotEmpty;
import lombok.Data;

@Entity
@Table(name = "plotter_circles")
@Data
@JsonIgnoreProperties({"hibernateLazyInitializer", "handler"})
public class PlotterCircles {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id")
    private int id;
    @Column(name = "diameter")
//    @NotEmpty(message = "Это обязательное поле!")
    private int diameter;
    @Column(name = "self_adhesive_paper_320x450_to_substrate")
    private int selfAdhesivePaper320x450ToSubstrate;
    @Column(name = "self_adhesive_paper_324x470_to_substrate")
    private int selfAdhesivePaper324x470ToSubstrate;
    @Column(name = "self_adhesive_paper_324x487_to_substrate")
    private int selfAdhesivePaper324x487ToSubstrate;
    @Column(name = "self_adhesive_upm_320x450_to_substrate")
    private int selfAdhesiveUPM320x450ToSubstrate;
    @Column(name = "paper_320x450")
    private int paper320x450;
    @Column(name = "paper_324x470")
    private int paper324x470;
    @Column(name = "paper_324x487")
    private int paper324x487;
}
