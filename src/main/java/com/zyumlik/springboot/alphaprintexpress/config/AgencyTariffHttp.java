package com.zyumlik.springboot.alphaprintexpress.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.OrRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.web.filter.OncePerRequestFilter;

public final class AgencyTariffHttp extends OncePerRequestFilter {
    public static final String PATH = "/api/prices/lamination/agency";
    public static final String RECONCILE = "/{id}/operations/reconcile";
    public static final String EXPECTED = "X-APE-Expected-Account";
    public static final String ACCOUNT_INSTANCE = "X-APE-Expected-Account-Instance";
    public static final String TARIFF_INSTANCE = "X-APE-Tariff-Instance";
    public static final String OPERATION_FORMAT = "X-APE-Operation-Format";
    public static final String KEY = "Idempotency-Key";
    public static final RequestMatcher ROUTES = new OrRequestMatcher(
            PathPatternRequestMatcher.withDefaults().matcher(HttpMethod.PUT, PATH + "/{id}"),
            PathPatternRequestMatcher.withDefaults().matcher(HttpMethod.POST, PATH + RECONCILE));
    private static final Pattern UUID_V4 = Pattern.compile("[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}");
    private static final Pattern ID = Pattern.compile("[1-9][0-9]{0,9}");

    public static String header(HttpServletRequest request, String name) {
        var values = Collections.list(request.getHeaders(name));
        if (values.isEmpty()) throw new HeaderException(428);
        if (values.size() != 1 || values.get(0).contains(",")) throw new HeaderException(400);
        return values.get(0);
    }

    public static UUID uuid(String token) {
        if (!UUID_V4.matcher(token).matches()) throw new HeaderException(400);
        return UUID.fromString(token);
    }

    public static int id(String token) {
        if (!ID.matcher(token).matches()) throw new HeaderException(400);
        try {
            return Integer.parseInt(token);
        } catch (NumberFormatException overflow) {
            throw new HeaderException(400);
        }
    }

    public static List<MediaType> accept(HttpServletRequest request) {
        return MediaType.parseMediaTypes(Collections.list(request.getHeaders(HttpHeaders.ACCEPT)));
    }

    public static double quality(List<MediaType> accepted, MediaType type) {
        if (accepted.isEmpty()) return 1;
        int specificity = -1;
        double quality = 0;
        for (var range : accepted) {
            if (!range.includes(type) || !range.getParameters().keySet().stream().allMatch("q"::equalsIgnoreCase)) continue;
            int current = range.isWildcardType() ? 0 : range.getSubtype().equals("*") ? 1 : 2;
            if (current > specificity) {
                specificity = current;
                quality = range.getQualityValue();
            } else if (current == specificity) quality = Math.max(quality, range.getQualityValue());
        }
        return quality;
    }

    public static MediaType problemType(HttpServletRequest request) {
        try {
            var accepted = accept(request);
            double json = quality(accepted, MediaType.APPLICATION_JSON);
            double problem = quality(accepted, MediaType.APPLICATION_PROBLEM_JSON);
            if (json == 0 && problem == 0) return null;
            return problem >= json ? MediaType.APPLICATION_PROBLEM_JSON : MediaType.APPLICATION_JSON;
        } catch (IllegalArgumentException invalid) {
            return null;
        }
    }

    public static void reject(HttpServletRequest request, HttpServletResponse response, ObjectMapper json,
                              int status, String code) throws IOException {
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        response.setStatus(status);
        var type = problemType(request);
        if (type == null) return;
        var problem = ProblemDetail.forStatus(HttpStatusCode.valueOf(status));
        problem.setProperty("code", code);
        response.setContentType(type.toString());
        json.writeValue(response.getOutputStream(), problem);
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !ROUTES.matches(request);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        chain.doFilter(request, response);
    }

    public static final class HeaderException extends IllegalArgumentException {
        private final int status;
        HeaderException(int status) { this.status = status; }
        public int status() { return status; }
    }
}
