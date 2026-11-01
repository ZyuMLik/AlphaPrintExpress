package com.zyumlik.springboot.alphaprintexpress.dto;

import com.zyumlik.springboot.alphaprintexpress.model.MyUser;
import lombok.Getter;
import lombok.AllArgsConstructor;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.Set;

@Getter
@AllArgsConstructor
public class UserViewDto {
    private final int id;
    private final String name;
    private final Set<String> roles;

    public static UserViewDto from(MyUser user) {
        Set<String> roles = new LinkedHashSet<>();
        if (user.getRoles() != null && !user.getRoles().isEmpty()) {
            roles.addAll(Arrays.asList(user.getRoles().split(",")));
        }
        return new UserViewDto(user.getId(), user.getName(), roles);
    }

    public String getRolesText() {
        return String.join(",", roles);
    }
}
