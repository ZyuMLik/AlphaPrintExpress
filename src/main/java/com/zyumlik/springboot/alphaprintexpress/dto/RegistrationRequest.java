package com.zyumlik.springboot.alphaprintexpress.dto;

import jakarta.validation.constraints.NotEmpty;
import lombok.Data;

@Data
public class RegistrationRequest {

    @NotEmpty(message = "Это обязательное поле!")
    private String name;

    @NotEmpty(message = "Это обязательное поле!")
    private String password;
}
