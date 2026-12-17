package com.zyumlik.springboot.alphaprintexpress.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.*;
import jakarta.servlet.http.*;
import org.springframework.dao.DataAccessException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;
import java.io.IOException;

/** Also covers database failure during remember-me restoration, before AccountStateFilter. */
public class AccountLookupFailureFilter extends OncePerRequestFilter {
    private final ObjectMapper json;
    public AccountLookupFailureFilter(ObjectMapper json) { this.json = json; }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain chain) throws ServletException, IOException {
        try {
            chain.doFilter(request, response);
        } catch (DataAccessException ex) {
            SecurityContextHolder.clearContext();
            if (response.isCommitted()) throw ex;
            response.resetBuffer();
            if (AgencyTariffHttp.ROUTES.matches(request)) {
                AgencyTariffHttp.reject(request, response, json, 503, "OPERATION_UNRESOLVED");
                return;
            }
            response.setStatus(HttpServletResponse.SC_SERVICE_UNAVAILABLE);
            response.setContentType("text/plain;charset=UTF-8");
            response.getWriter().write("Проверка прав временно недоступна");
        }
    }
}
