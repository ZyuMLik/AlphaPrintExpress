package com.zyumlik.springboot.alphaprintexpress.config;

import com.zyumlik.springboot.alphaprintexpress.repository.UserRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.boot.autoconfigure.security.servlet.PathRequest;
import org.springframework.dao.DataAccessException;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.authentication.RememberMeAuthenticationToken;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.logout.CookieClearingLogoutHandler;
import org.springframework.security.web.authentication.logout.SecurityContextLogoutHandler;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.web.filter.OncePerRequestFilter;
import java.io.IOException;

/** Runs after session and remember-me restoration, before authorization. No authority cache. */
public class AccountStateFilter extends OncePerRequestFilter {
    private final UserRepository repository;
    private final String rememberMeKey;

    private final ObjectMapper json;

    public AccountStateFilter(UserRepository repository, String rememberMeKey, ObjectMapper json) {
        this.repository = repository;
        this.rememberMeKey = rememberMeKey;
        this.json = json;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return ("GET".equals(request.getMethod()) || "HEAD".equals(request.getMethod()))
                && (PathRequest.toStaticResources().atCommonLocations().matches(request)
                    || new org.springframework.security.web.util.matcher.AntPathRequestMatcher("/img/**").matches(request)
                    || new org.springframework.security.web.util.matcher.AntPathRequestMatcher("/favicon/**").matches(request));
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain chain) throws ServletException, IOException {
        Authentication previous = SecurityContextHolder.getContext().getAuthentication();
        if (previous == null || !previous.isAuthenticated() || previous instanceof AnonymousAuthenticationToken) {
            chain.doFilter(request, response);
            return;
        }
        if (!(previous.getPrincipal() instanceof MyUserDetails principal)) {
            rejectDeleted(request, response, previous);
            return;
        }
        MyUserDetails current;
        try {
            var account = repository.findById((long) principal.getAccountId());
            if (principal.getAccountInstanceUuid() == null || account.isEmpty() ||
                    !principal.getAccountInstanceUuid().equals(account.get().getAccountInstanceUuid())) {
                rejectDeleted(request, response, previous);
                return;
            }
            current = new MyUserDetails(account.get());
        } catch (DataAccessException ex) {
            // Keep the persisted session for a retry; never continue with stale authorities.
            SecurityContextHolder.clearContext();
            if (AgencyTariffHttp.ROUTES.matches(request)) {
                AgencyTariffHttp.reject(request, response, json, 503, "OPERATION_UNRESOLVED");
                return;
            }
            response.setStatus(HttpServletResponse.SC_SERVICE_UNAVAILABLE);
            response.setContentType("text/plain;charset=UTF-8");
            response.getWriter().write("Проверка прав временно недоступна");
            return;
        }
        org.springframework.security.authentication.AbstractAuthenticationToken refreshed =
                previous instanceof RememberMeAuthenticationToken
                        ? new RememberMeAuthenticationToken(rememberMeKey, current, current.getAuthorities())
                        : UsernamePasswordAuthenticationToken.authenticated(current, null, current.getAuthorities());
        refreshed.setDetails(previous.getDetails());
        var context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(refreshed);
        SecurityContextHolder.setContext(context);
        new HttpSessionSecurityContextRepository().saveContext(context, request, response);
        chain.doFilter(request, response);
    }

    private void rejectDeleted(HttpServletRequest request, HttpServletResponse response,
                               Authentication authentication) throws IOException {
        new SecurityContextLogoutHandler().logout(request, response, authentication);
        new CookieClearingLogoutHandler("remember-me").logout(request, response, authentication);
        if (AgencyTariffHttp.ROUTES.matches(request)) {
            AgencyTariffHttp.reject(request, response, json, 401, "AUTHENTICATION_REQUIRED");
        } else response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
    }
}
