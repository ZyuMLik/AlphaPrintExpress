package com.zyumlik.springboot.alphaprintexpress.config;

import com.zyumlik.springboot.alphaprintexpress.service.MyUserDetailService;
import org.springframework.boot.autoconfigure.web.servlet.WebMvcAutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configuration.WebSecurityConfiguration;
import org.springframework.security.config.annotation.web.configurers.AbstractAuthenticationFilterConfigurer;
import org.springframework.security.config.annotation.web.configurers.RememberMeConfigurer;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.RememberMeServices;
import org.springframework.security.web.authentication.rememberme.TokenBasedRememberMeServices;
import org.springframework.beans.factory.annotation.Value;

@Configuration
@EnableWebSecurity
@EnableMethodSecurity
public class SecurityConfig {

    @Value("${APE_REMEMBER_ME_KEY}")
    private String rememberMeKey;



    @Bean
    public UserDetailsService userDetailsService() {
        return new MyUserDetailService();

    }

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http,
            com.zyumlik.springboot.alphaprintexpress.repository.UserRepository repository) throws Exception {
        return http.csrf(Customizer.withDefaults())
                .addFilterBefore(new AccountLookupFailureFilter(),
                        org.springframework.security.web.authentication.rememberme.RememberMeAuthenticationFilter.class)
                .addFilterAfter(new AccountStateFilter(repository, rememberMeKey),
                        org.springframework.security.web.authentication.rememberme.RememberMeAuthenticationFilter.class)
                .authorizeHttpRequests(auth -> auth.requestMatchers("/**").permitAll()
                        .requestMatchers("/").authenticated())
                .formLogin(AbstractAuthenticationFilterConfigurer::permitAll)
                .rememberMe((remember) -> remember
                        .rememberMeServices(rememberMeServices(userDetailsService()))
                )
                .logout(logout -> logout.logoutSuccessUrl("/"))
                .build();
    }


    @Bean
    RememberMeServices rememberMeServices(UserDetailsService userDetailsService) {
        return new TokenBasedRememberMeServices(
                rememberMeKey,
                userDetailsService,
                TokenBasedRememberMeServices.RememberMeTokenAlgorithm.SHA256
        );
    }


    @Bean
    public AuthenticationProvider authenticationProvider() {
        DaoAuthenticationProvider provider = new DaoAuthenticationProvider();
        provider.setUserDetailsService(userDetailsService());
        provider.setPasswordEncoder(passwordEncoder());
        return provider;
    }

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }
}
