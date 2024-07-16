package com.zyumlik.springboot.alphaprintexpress.model;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import jakarta.persistence.*;
import jakarta.validation.constraints.NotEmpty;
import lombok.Data;
import java.util.Date;


@Entity
@Table(name = "papers")
@Data
@JsonIgnoreProperties({"hibernateLazyInitializer", "handler"})
public class Paper {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id")
    private int id;
    @Column(name = "cell")
    @NotEmpty(message = "Это обязательное поле!")
    private String cell; // ячека
    @Column(name = "name")
    @NotEmpty(message = "Это обязательное поле!")
    private String name;
    @Column(name = "density")
    private int density; // плотность
    @Column(name = "width")
    private int width;
    @Column(name = "height")
    private int height;
    @Column(name = "sheets")
    private int sheets;
    @Column(name = "date_of_changes")
    private Date DateOfChanges;

}
