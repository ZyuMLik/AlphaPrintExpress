package com.zyumlik.springboot.alphaprintexpress.config;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.web.authentication.rememberme.InvalidCookieException;
import org.springframework.security.web.authentication.rememberme.TokenBasedRememberMeServices;

final class InstanceRememberMeServices extends TokenBasedRememberMeServices {
    private static final String FORMAT = "APE-INSTANCE-1";
    private static final RememberMeTokenAlgorithm ALGORITHM = RememberMeTokenAlgorithm.SHA256;

    InstanceRememberMeServices(String key, UserDetailsService accounts) {
        super(key, accounts, ALGORITHM);
    }

    @Override
    public void onLoginSuccess(HttpServletRequest request, HttpServletResponse response, Authentication auth) {
        if (!(auth.getPrincipal() instanceof MyUserDetails account) || account.getAccountInstanceUuid() == null) return;
        int lifetime = calculateLoginLifetime(request, auth);
        long expiry = System.currentTimeMillis() + 1000L * (lifetime < 0 ? getTokenValiditySeconds() : lifetime);
        setCookie(new String[]{account.getUsername(), Long.toString(expiry), FORMAT, signature(account, expiry)},
                lifetime, request, response);
    }

    @Override
    protected UserDetails processAutoLoginCookie(String[] tokens, HttpServletRequest request, HttpServletResponse response) {
        if (tokens.length != 4 || !FORMAT.equals(tokens[2])) throw new InvalidCookieException("Old remember-me format");
        long expiry;
        try {
            expiry = Long.parseLong(tokens[1]);
        } catch (NumberFormatException failure) {
            throw new InvalidCookieException("Invalid remember-me expiry");
        }
        if (isTokenExpired(expiry)) throw new InvalidCookieException("Remember-me expired");
        var user = getUserDetailsService().loadUserByUsername(tokens[0]);
        if (!(user instanceof MyUserDetails account) || account.getAccountInstanceUuid() == null ||
                !MessageDigest.isEqual(signature(account, expiry).getBytes(StandardCharsets.US_ASCII),
                        tokens[3].getBytes(StandardCharsets.US_ASCII))) {
            throw new InvalidCookieException("Invalid remember-me signature");
        }
        return account;
    }

    private String signature(MyUserDetails account, long expiry) {
        return makeTokenSignature(expiry, FORMAT + ":" + account.getAccountInstanceUuid() + ":" + account.getUsername(),
                account.getPassword(), ALGORITHM);
    }
}
