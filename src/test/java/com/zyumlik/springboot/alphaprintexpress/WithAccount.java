package com.zyumlik.springboot.alphaprintexpress;

import com.zyumlik.springboot.alphaprintexpress.config.MyUserDetails;
import com.zyumlik.springboot.alphaprintexpress.model.MyUser;
import com.zyumlik.springboot.alphaprintexpress.repository.UserRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.test.context.support.WithSecurityContext;
import org.springframework.security.test.context.support.WithSecurityContextFactory;
import java.lang.annotation.*;
import java.util.Arrays;
import java.util.Optional;
import static org.mockito.Mockito.when;

@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.TYPE, ElementType.METHOD})
@WithSecurityContext(factory = WithAccount.Factory.class)
public @interface WithAccount {
    String username() default "user";
    String[] roles() default {"USER"};
    String[] authorities() default {};

    class Factory implements WithSecurityContextFactory<WithAccount> {
        @Autowired UserRepository repository;
        public SecurityContext createSecurityContext(WithAccount annotation) {
            String[] roles = annotation.authorities().length == 0
                    ? Arrays.stream(annotation.roles()).map(r -> "ROLE_" + r).toArray(String[]::new)
                    : annotation.authorities();
            MyUser actor = TestAccounts.account(1, annotation.username(), String.join(",", roles));
            when(repository.findById(1L)).thenReturn(Optional.of(actor));
            when(repository.findForUpdate(1)).thenReturn(Optional.of(actor));
            var principal = new MyUserDetails(actor);
            var context = SecurityContextHolder.createEmptyContext();
            context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(principal, null, principal.getAuthorities()));
            return context;
        }
    }
}
