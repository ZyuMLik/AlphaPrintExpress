package com.zyumlik.springboot.alphaprintexpress.model;

import com.fasterxml.jackson.annotation.JsonIgnore;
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
    @Version
    @JsonIgnore
    @Column(name = "version", nullable = false)
    private Long version;
    @Column(name = "date_of_changes")
    private Date dateOfChanges;

    @ManyToOne(cascade = {CascadeType.PERSIST, CascadeType.DETACH, CascadeType.REFRESH, CascadeType.MERGE})
    @JoinColumn(name = "office_id")
    private Office officePaper;

//    @Override
//    public String toString() {
//        return "Paper{" +
//                "id=" + id +
//                ", cell='" + cell + '\'' +
//                ", name='" + name + '\'' +
//                ", density=" + density +
//                ", width=" + width +
//                ", height=" + height +
//                ", sheets=" + sheets +
//                ", dateOfChanges=" + dateOfChanges +
//                '}';
//    }
}
