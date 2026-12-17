package com.zyumlik.springboot.alphaprintexpress.model;

import com.fasterxml.jackson.annotation.JsonIgnore;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Setter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import jakarta.persistence.*;
import jakarta.validation.constraints.NotEmpty;
import jakarta.websocket.OnError;
import lombok.Data;
import org.aspectj.lang.annotation.DeclareError;
import org.hibernate.validator.constraints.UniqueElements;

@Data
@Entity
@Table(name = "users")
@org.hibernate.annotations.DynamicUpdate
public class MyUser {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private int id;

    @JsonIgnore
    @Setter(AccessLevel.NONE)
    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "account_instance_uuid", columnDefinition = "BINARY(16)", nullable = false, unique = true, updatable = false)
    private UUID accountInstanceUuid = UUID.randomUUID();

    @NotEmpty(message = "Это обязательное поле!")
    private String name;

    @NotEmpty(message = "Это обязательное поле!")
    @lombok.ToString.Exclude
    private String password;

    private String roles;

}
