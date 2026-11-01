package com.zyumlik.springboot.alphaprintexpress.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Getter;
import lombok.Setter;
import java.util.LinkedHashSet;
import java.util.Set;

@Getter
@Setter
public class UserEditRequest {
    @NotBlank(message = "Укажите логин")
    @Size(max = 255, message = "Логин не должен превышать 255 символов")
    @Pattern(regexp = "[^\\p{Cc}]*", message = "Логин не должен содержать управляющие символы")
    private String name;

    @NotEmpty(message = "Выберите хотя бы одну роль")
    private Set<@NotBlank(message = "Недопустимая роль")
            @Pattern(regexp = "ROLE_USER|ROLE_MANAGER|ROLE_ADMIN|ROLE_SUPER_ADMIN",
                    message = "Недопустимая роль") String> roles = new LinkedHashSet<>();
}
