package com.zyumlik.springboot.alphaprintexpress.model;

import jakarta.persistence.*;
import jakarta.validation.constraints.NotEmpty;
import lombok.Data;

import java.util.Date;


@Entity
@Table(name = "papers")
@Data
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
//    @Column(name = "price")
//    private int price;
    @Column(name = "date_of_changes")
    private Date DateOfChanges;

//    public Paper(String name, String cell, int width, int height, int density, int sheets, int price) {
//        this.name = name;
//        this.cell = cell;
//        this.width = width;
//        this.height = height;
//        this.density = density;
//        this.sheets = sheets;
////        this.price = price;
//    }
//
//    public Paper() {
//    }
//
//    @Override
//    public String toString() {
//        return "Paper{" +
//                "name='" + name + '\'' +
//                ", cell='" + cell + '\'' +
//                ", width=" + width +
//                ", height=" + height +
//                ", density=" + density +
//                ", sheets=" + sheets +
//                '}';
//    }
//
//    public int getId() {
//        return id;
//    }
//
//    public void setId(int id) {
//        this.id = id;
//    }
//
//    public String getName() {
//        return name;
//    }
//
//    public void setName(String name) {
//        this.name = name;
//    }
//
//    public String getCell() {
//        return cell;
//    }
//
//    public void setCell(String cell) {
//        this.cell = cell;
//    }
//
//    public int getWidth() {
//        return width;
//    }
//
//    public void setWidth(int width) {
//        this.width = width;
//    }
//
//    public int getHeight() {
//        return height;
//    }
//
//    public void setHeight(int height) {
//        this.height = height;
//    }
//
//    public int getDensity() {
//        return density;
//    }
//
//    public void setDensity(int density) {
//        this.density = density;
//    }
//
//    public int getSheets() {
//        return sheets;
//    }
//
//    public void setSheets(int sheets) {
//        this.sheets = sheets;
//    }
//
////    public int getPrice() {
////        return price;
////    }
////
////    public void setPrice(int price) {
////        this.price = price;
////    }
//
//    public Date getDateOfChanges() {
//        return DateOfChanges;
//    }
//
//    public void setDateOfChanges(Date dateOfChanges) {
//        DateOfChanges = dateOfChanges;
//    }
}
