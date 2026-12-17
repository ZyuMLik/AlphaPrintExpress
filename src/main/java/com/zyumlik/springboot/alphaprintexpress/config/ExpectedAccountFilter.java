package com.zyumlik.springboot.alphaprintexpress.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

/** Keeps recovery in an open Papers page bound to its original account. */
final class ExpectedAccountFilter extends OncePerRequestFilter {
    private final ObjectMapper json;

    ExpectedAccountFilter(ObjectMapper json) { this.json = json; }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws IOException, ServletException {
        if (AgencyTariffHttp.ROUTES.matches(request)) {
            var auth = SecurityContextHolder.getContext().getAuthentication();
            if (auth == null || !auth.isAuthenticated() || !(auth.getPrincipal() instanceof MyUserDetails account)) {
                AgencyTariffHttp.reject(request, response, json, 401, "AUTHENTICATION_REQUIRED");
                return;
            }
            if (account.getAuthorities().stream().noneMatch(role -> "ROLE_ADMIN".equals(role.getAuthority()))) {
                AgencyTariffHttp.reject(request, response, json, 403, "ACCESS_DENIED");
                return;
            }
            try {
                int id = AgencyTariffHttp.id(AgencyTariffHttp.header(request, AgencyTariffHttp.EXPECTED));
                var instance = AgencyTariffHttp.uuid(AgencyTariffHttp.header(request, AgencyTariffHttp.ACCOUNT_INSTANCE));
                var type = request.getContentType();
                if (type == null || !type.split(";", 2)[0].trim().equalsIgnoreCase("application/json")) {
                    AgencyTariffHttp.reject(request, response, json, 415, "UNSUPPORTED_MEDIA_TYPE");
                    return;
                }
                if (id != account.getAccountId() || !instance.equals(account.getAccountInstanceUuid())) {
                    response.setHeader("X-APE-Request-Error", "account-changed");
                    AgencyTariffHttp.reject(request, response, json, 403, "ACCOUNT_CHANGED");
                    return;
                }
            } catch (AgencyTariffHttp.HeaderException invalid) {
                AgencyTariffHttp.reject(request, response, json, invalid.status(), "INVALID_OPERATION_HEADER");
                return;
            }
            chain.doFilter(request, response);
            return;
        }
        String expected = request.getHeader("X-APE-Expected-Account");
        if (expected != null) {
            var authentication = SecurityContextHolder.getContext().getAuthentication();
            if (authentication == null || !(authentication.getPrincipal() instanceof MyUserDetails user)) {
                response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
                return;
            }
            if (!expected.equals(Integer.toString(user.getAccountId()))) {
                response.setHeader("X-APE-Request-Error", "account-changed");
                response.setStatus(HttpServletResponse.SC_FORBIDDEN);
                return;
            }
        }
        chain.doFilter(request, response);
    }
}
