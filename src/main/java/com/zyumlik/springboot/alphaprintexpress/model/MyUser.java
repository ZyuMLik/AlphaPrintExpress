package com.zyumlik.springboot.alphaprintexpress.model;

import jakarta.persistence.*;
import jakarta.validation.constraints.NotEmpty;
import jakarta.websocket.OnError;
import lombok.Data;
import org.aspectj.lang.annotation.DeclareError;
import org.hibernate.validator.constraints.UniqueElements;

@Data
@Entity
@Table(name = "users")
public class MyUser {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private int id;

    @NotEmpty(message = "Это обязательное поле!")
    private String name;

    @NotEmpty(message = "Это обязательное поле!")
    private String password;

    private String roles;

}
