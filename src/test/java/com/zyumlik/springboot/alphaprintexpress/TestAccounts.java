package com.zyumlik.springboot.alphaprintexpress;

import com.zyumlik.springboot.alphaprintexpress.config.MyUserDetails;
import com.zyumlik.springboot.alphaprintexpress.model.MyUser;
import com.zyumlik.springboot.alphaprintexpress.repository.UserRepository;
import java.util.Optional;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;

public final class TestAccounts {
    public static MyUser account(int id, String name, String roles) {
        MyUser account = new MyUser();
        account.setId(id); account.setName(name); account.setRoles(roles);
        account.setPassword("synthetic-hash");
        return account;
    }
    public static org.springframework.test.web.servlet.request.RequestPostProcessor login(UserRepository repository, String role) {
        MyUser account = account(1, "actor", "ROLE_" + role);
        when(repository.findById(1L)).thenReturn(Optional.of(account));
        return user(new MyUserDetails(account));
    }
}
