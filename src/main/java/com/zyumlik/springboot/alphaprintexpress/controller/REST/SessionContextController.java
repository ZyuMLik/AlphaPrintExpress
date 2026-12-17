package com.zyumlik.springboot.alphaprintexpress.controller.REST;

import com.zyumlik.springboot.alphaprintexpress.config.MyUserDetails;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class SessionContextController {
    public static final String PATH = "/api/session-context";

    @GetMapping(PATH)
    public ResponseEntity<Context> context(Authentication authentication,
                                           @RequestAttribute("_csrf") CsrfToken csrf) {
        var account = authentication != null && authentication.getPrincipal() instanceof MyUserDetails user
                ? user : null;
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(new Context(account == null ? null : Integer.toString(account.getAccountId()),
                        account == null ? null : account.getAccountInstanceUuid(), hasAuthority(authentication, "ROLE_ADMIN"),
                        hasAuthority(authentication, "ROLE_SUPER_ADMIN"), csrf.getHeaderName(), csrf.getToken()));
    }

    private static boolean hasAuthority(Authentication authentication, String authority) {
        return authentication != null &&
                authentication.getAuthorities().stream().anyMatch(role -> authority.equals(role.getAuthority()));
    }

    public record Context(String accountId, java.util.UUID accountInstanceUuid, boolean paperAdmin, boolean paperDelete, String csrfHeader, String csrfToken) {}
}
